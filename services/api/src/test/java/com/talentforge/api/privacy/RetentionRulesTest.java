package com.talentforge.api.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.talentforge.api.access.OrganizationAccess;
import com.talentforge.api.identity.MembershipRepository;
import com.talentforge.api.identity.Role;
import com.talentforge.api.web.ApiError.FieldIssue;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.slf4j.LoggerFactory;

/**
 * Retention and erasure rules below the HTTP layer: policy boundaries, the
 * exact cut-off instants, when a run reports that more is due, the order of
 * deletions, the scheduler going on after one organization fails, and logs
 * that never carry database messages.
 */
class RetentionRulesTest {

    private static final UUID ORG = UUID.fromString("00000000-0000-4000-8000-0000000000aa");
    private static final UUID OTHER_ORG = UUID.fromString("00000000-0000-4000-8000-0000000000bb");
    private static final UUID THIRD_ORG = UUID.fromString("00000000-0000-4000-8000-0000000000cc");
    private static final UUID ADMIN = UUID.fromString("00000000-0000-4000-8000-000000000003");
    private static final UUID APPLICANT = UUID.fromString("00000000-0000-4000-8000-00000000c001");
    /** A leap day, so subtracting days crosses February 29 and a year boundary. */
    private static final Instant NOW = Instant.parse("2028-02-29T23:59:59.999999999Z");
    private static final OffsetDateTime NOW_AT = OffsetDateTime.parse("2028-02-29T23:59:59.999999Z");
    private static final int BATCH = 5;

    private final MembershipRepository memberships = mock(MembershipRepository.class);
    private final PrivacyStore store = mock(PrivacyStore.class);
    private final List<PrivacyStore.RunRow> runs = new ArrayList<>();
    private PrivacyService service;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        when(memberships.findRole(ORG, ADMIN)).thenReturn(Optional.of(Role.ADMIN));
        when(store.findPolicy(any())).thenReturn(Optional.empty());
        when(store.tryLockRetention(any())).thenReturn(true);
        doAnswer(call -> runs.add(call.getArgument(0))).when(store).insertRun(any());
        service = new PrivacyService(new OrganizationAccess(memberships), store, Clock.fixed(NOW, ZoneOffset.UTC),
                365, 180, BATCH);
        logs = new ListAppender<>();
        logs.start();
        logger(PrivacyService.class).addAppender(logs);
        logger(RetentionScheduler.class).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        logger(PrivacyService.class).detachAppender(logs);
        logger(RetentionScheduler.class).detachAppender(logs);
    }

    // ---- policy boundaries --------------------------------------------------------------------------------

    @Test
    void periodsAtTheBoundariesAreAccepted() {
        when(store.insertPolicy(eq(ORG), anyInt(), anyInt(), eq(ADMIN), any())).thenReturn(true);
        service.updatePolicy(ADMIN, ORG, new RetentionPolicyRequest(1095, 1095, null));
        service.updatePolicy(ADMIN, ORG, new RetentionPolicyRequest(30, 30, null));
        verify(store).insertPolicy(ORG, 1095, 1095, ADMIN, NOW_AT);
        verify(store).insertPolicy(ORG, 30, 30, ADMIN, NOW_AT);
    }

    @Test
    void periodsOnePastTheBoundariesAreRefused() {
        assertThat(policyFields(new RetentionPolicyRequest(1096, 30, null))).containsExactly("applicationDays");
        assertThat(policyFields(new RetentionPolicyRequest(365, 29, null))).containsExactly("resumeDays");
        assertThat(policyFields(new RetentionPolicyRequest(31, 32, null))).containsExactly("resumeDays");
        assertThat(policyFields(new RetentionPolicyRequest(null, null, null)))
                .containsExactly("applicationDays", "resumeDays");
        assertThat(policyFields(new RetentionPolicyRequest(365, 180, -1L))).containsExactly("version");
        assertThat(policyFields(null)).containsExactly("applicationDays", "resumeDays");
        verify(store, never()).insertPolicy(any(), anyInt(), anyInt(), any(), any());
        verify(store, never()).updatePolicy(any(), anyInt(), anyInt(), anyLong(), any(), any());
    }

    @Test
    void creatingAPolicyThatAlreadyExistsIsStale() {
        when(store.findPolicy(ORG)).thenReturn(Optional.of(new PrivacyStore.PolicyRow(365, 180, 2, ADMIN, NOW_AT)));
        assertThatThrownBy(() -> service.updatePolicy(ADMIN, ORG, new RetentionPolicyRequest(400, 200, null)))
                .isInstanceOf(PrivacyRequestException.class);
        verify(store, never()).insertPolicy(any(), anyInt(), anyInt(), any(), any());
    }

    // ---- runs ---------------------------------------------------------------------------------------------

    @Test
    void cutOffsAreExactlyThePeriodBeforeTheStartToTheMicrosecond() {
        when(store.findPolicy(ORG)).thenReturn(Optional.of(new PrivacyStore.PolicyRow(366, 30, 1, ADMIN, NOW_AT)));
        RetentionRunResponse run = service.runNow(ADMIN, ORG, null);
        assertThat(run.applicationsClosedBefore()).isEqualTo(OffsetDateTime.parse("2027-02-28T23:59:59.999999Z"));
        assertThat(run.resumesClosedBefore()).isEqualTo(OffsetDateTime.parse("2028-01-30T23:59:59.999999Z"));
        verify(store).lockDueResumes(ORG, OffsetDateTime.parse("2028-01-30T23:59:59.999999Z"), BATCH);
        verify(store).lockDueApplications(ORG, OffsetDateTime.parse("2027-02-28T23:59:59.999999Z"), BATCH);
    }

    @Test
    void resumesGoFirstThenApplicationsThenApplicantsLeftWithoutAny() {
        List<UUID> resumes = ids(1);
        List<UUID> applications = ids(2);
        List<UUID> applicants = ids(1);
        when(store.lockDueResumes(any(), any(), anyInt())).thenReturn(resumes);
        when(store.lockDueApplications(any(), any(), anyInt())).thenReturn(applications);
        when(store.lockApplicantsWithoutApplications(any(), anyInt())).thenReturn(applicants);
        service.runNow(ADMIN, ORG, new RetentionRunRequest(false));
        InOrder order = inOrder(store);
        order.verify(store).tryLockRetention(ORG);
        order.verify(store).deleteResumes(eq(ORG), eq(resumes), any());
        order.verify(store).countResumesOf(ORG, applications);
        order.verify(store).deleteApplications(eq(ORG), eq(applications), any());
        order.verify(store).deleteApplicantsWithoutApplications(ORG, applicants);
        order.verify(store).insertRun(any());
    }

    @Test
    void moreIsDueOnlyWhenSomeStepFilledTheBatch() {
        when(store.lockDueResumes(any(), any(), anyInt())).thenReturn(ids(BATCH - 1));
        when(store.lockDueApplications(any(), any(), anyInt())).thenReturn(ids(BATCH - 1));
        when(store.lockApplicantsWithoutApplications(any(), anyInt())).thenReturn(ids(BATCH - 1));
        assertThat(service.runNow(ADMIN, ORG, null).moreDue()).isFalse();

        when(store.lockApplicantsWithoutApplications(any(), anyInt())).thenReturn(ids(BATCH));
        assertThat(service.runNow(ADMIN, ORG, null).moreDue()).isTrue();
    }

    @Test
    void aDryRunOneUnderTheCapIsNotMoreDue() {
        when(store.countDueResumes(eq(ORG), any(), eq(BATCH + 1))).thenReturn(BATCH);
        when(store.countDueApplications(eq(ORG), any(), eq(BATCH + 1))).thenReturn(BATCH);
        when(store.countApplicantsLeftWithoutApplications(eq(ORG), any(), eq(BATCH + 1))).thenReturn(BATCH);
        RetentionRunResponse run = service.runNow(ADMIN, ORG, new RetentionRunRequest(true));
        assertThat(run.moreDue()).isFalse();
        verify(store, never()).deleteResumes(any(), anyList(), any());
        verify(store, never()).deleteApplications(any(), anyList(), any());
        verify(store, never()).deleteApplicantsWithoutApplications(any(), anyList());
    }

    @Test
    void aRunNeverFinishesBeforeItStarted() {
        Clock backwards = new Clock() {
            private int calls;

            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                // The wall clock steps back one second between start and finish.
                return calls++ == 0 ? NOW : NOW.minusSeconds(1);
            }
        };
        PrivacyService stepping = new PrivacyService(new OrganizationAccess(memberships), store, backwards, 365,
                180, BATCH);
        stepping.runScheduled(ORG);
        assertThat(runs).singleElement().satisfies(run -> assertThat(run.finishedAt()).isEqualTo(run.startedAt()));
    }

    // ---- scheduler ----------------------------------------------------------------------------------------

    @Test
    void theSchedulerGoesOnAfterOneOrganizationFailsAndLogsNoDatabaseText() {
        when(store.organizationIds()).thenReturn(List.of(ORG, OTHER_ORG, THIRD_ORG));
        when(store.lockDueResumes(eq(OTHER_ORG), any(), anyInt())).thenThrow(new IllegalStateException(
                "duplicate key value violates constraint: (email)=(ada@example.com)"));
        new RetentionScheduler(service).runDaily();

        assertThat(runs).extracting(PrivacyStore.RunRow::organizationId).containsExactly(ORG, THIRD_ORG);
        assertThat(runs).allSatisfy(run -> {
            assertThat(run.source()).isEqualTo("scheduled");
            assertThat(run.requestedBy()).isNull();
        });
        assertThat(logs.list).anySatisfy(event -> assertThat(event.getFormattedMessage())
                .contains(OTHER_ORG.toString()).contains("IllegalStateException"));
        assertThat(logs.list).anySatisfy(event -> assertThat(event.getFormattedMessage())
                .contains("1 failed organizations"));
        assertThat(logs.list).allSatisfy(event -> {
            assertThat(event.getFormattedMessage()).doesNotContain("ada@example.com");
            assertThat(event.getThrowableProxy()).isNull();
        });
    }

    @Test
    void aLockedOrganizationIsSkippedWithoutARecord() {
        when(store.organizationIds()).thenReturn(List.of(ORG, OTHER_ORG));
        when(store.tryLockRetention(ORG)).thenReturn(false);
        new RetentionScheduler(service).runDaily();
        assertThat(runs).extracting(PrivacyStore.RunRow::organizationId).containsExactly(OTHER_ORG);
        verify(store, never()).lockDueResumes(eq(ORG), any(), anyInt());
    }

    // ---- erasure ------------------------------------------------------------------------------------------

    @Test
    void erasureCountsTodaysSummaryTokensFromTheStartOfTheUtcDay() {
        when(store.findErasure(ORG, APPLICANT)).thenReturn(Optional.empty());
        when(store.lockApplicant(ORG, APPLICANT)).thenReturn(true);
        when(store.countForErasure(any(), any(), any())).thenReturn(new PrivacyStore.ErasureCounts(1, 0, 0, 0, 0, 0));
        service.erase(ADMIN, ORG, APPLICANT, new ErasureRequest("duplicate"));
        verify(store).countForErasure(ORG, APPLICANT, OffsetDateTime.parse("2028-02-29T00:00:00Z"));
        InOrder order = inOrder(store);
        order.verify(store).lockApplicant(ORG, APPLICANT);
        order.verify(store).countForErasure(any(), any(), any());
        order.verify(store).deleteApplicant(ORG, APPLICANT);
        order.verify(store).insertErasure(any());
    }

    @Test
    void erasureLogsIdsAndCountsOnly() {
        when(store.findErasure(ORG, APPLICANT)).thenReturn(Optional.empty());
        when(store.lockApplicant(ORG, APPLICANT)).thenReturn(true);
        when(store.countForErasure(any(), any(), any())).thenReturn(new PrivacyStore.ErasureCounts(2, 1, 1, 1, 1, 9));
        service.erase(ADMIN, ORG, APPLICANT, new ErasureRequest("applicant_request"));
        assertThat(logs.list).singleElement().satisfies(event -> assertThat(event.getFormattedMessage())
                .isEqualTo("applicant " + APPLICANT + " erased from organization " + ORG + " by user " + ADMIN
                        + " (applicant_request): 2 applications, 1 resumes, 1 interviews, 1 scorecards, 1 summaries"));
    }

    @Test
    void reasonsAreMatchedExactly() {
        for (String reason : List.of("Applicant_Request", "applicant_request ", "gdpr", "")) {
            assertThatThrownBy(() -> service.erase(ADMIN, ORG, APPLICANT, new ErasureRequest(reason)))
                    .isInstanceOf(PrivacyValidationException.class);
        }
        verify(store, times(0)).findErasure(any(), any());
        verify(store, never()).deleteApplicant(any(), any());
    }

    // ---- helpers ------------------------------------------------------------------------------------------

    private List<String> policyFields(RetentionPolicyRequest request) {
        try {
            service.updatePolicy(ADMIN, ORG, request);
        } catch (PrivacyValidationException ex) {
            return ex.getFields().stream().map(FieldIssue::field).toList();
        }
        throw new AssertionError("expected the policy to be refused");
    }

    private static List<UUID> ids(int count) {
        return IntStream.range(0, count).mapToObj(i -> UUID.randomUUID()).toList();
    }

    private static Logger logger(Class<?> type) {
        return (Logger) LoggerFactory.getLogger(type);
    }
}
