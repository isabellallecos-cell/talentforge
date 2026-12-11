package com.talentforge.api.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.talentforge.api.access.OrganizationAccess;
import com.talentforge.api.identity.AppUserDetails;
import com.talentforge.api.identity.MembershipRepository;
import com.talentforge.api.identity.Role;
import com.talentforge.api.security.SecurityConfig;
import com.talentforge.api.web.ApiExceptionHandler;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP contract of retention policies, retention runs and erasure through the real service; SQL is mocked. */
@WebMvcTest(PrivacyController.class)
@Import({SecurityConfig.class, ApiExceptionHandler.class, OrganizationAccess.class, PrivacyService.class,
        PrivacyControllerTest.Beans.class})
@TestPropertySource(properties = "talentforge.privacy.retention-batch-limit=3")
class PrivacyControllerTest {

    private static final UUID ORG = UUID.fromString("00000000-0000-4000-8000-0000000000aa");
    private static final UUID ADMIN = UUID.fromString("00000000-0000-4000-8000-000000000003");
    private static final UUID RECRUITER = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID MANAGER = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID STRANGER = UUID.fromString("00000000-0000-4000-8000-000000000077");
    private static final UUID APPLICANT = UUID.fromString("00000000-0000-4000-8000-00000000c001");
    private static final Instant NOW = Instant.parse("2026-03-09T10:15:30.123456789Z");
    private static final OffsetDateTime NOW_AT = OffsetDateTime.parse("2026-03-09T10:15:30.123456Z");

    @TestConfiguration
    static class Beans {
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private UserDetailsService userDetailsService;

    @MockitoBean
    private MembershipRepository memberships;

    @MockitoBean
    private PrivacyStore store;

    private final List<PrivacyStore.RunRow> runs = new ArrayList<>();

    @BeforeEach
    void setUp() {
        Map<UUID, Role> roles = Map.of(ADMIN, Role.ADMIN, RECRUITER, Role.RECRUITER, MANAGER, Role.HIRING_MANAGER);
        when(memberships.findRole(any(), any())).thenAnswer(call -> ORG.equals(call.getArgument(0))
                ? Optional.ofNullable(roles.get(call.<UUID>getArgument(1)))
                : Optional.empty());
        when(store.findPolicy(ORG)).thenReturn(Optional.empty());
        when(store.tryLockRetention(ORG)).thenReturn(true);
        org.mockito.Mockito.doAnswer(call -> runs.add(call.getArgument(0))).when(store).insertRun(any());
    }

    // ---- access -------------------------------------------------------------------------------------------

    @Test
    void onlyAdminsManagePrivacy() throws Exception {
        for (UUID actor : List.of(RECRUITER, MANAGER)) {
            mvc.perform(get("/v1/organizations/{o}/privacy/retention-policy", ORG).with(user(as(actor))))
                    .andExpect(status().isForbidden());
            mvc.perform(post("/v1/organizations/{o}/privacy/retention-runs", ORG).with(csrf()).with(user(as(actor))))
                    .andExpect(status().isForbidden());
            mvc.perform(erase(actor, "{\"reason\":\"applicant_request\"}")).andExpect(status().isForbidden());
        }
        mvc.perform(get("/v1/organizations/{o}/privacy/erasures", ORG).with(user(as(STRANGER))))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("not_found"));
        verify(store, never()).deleteApplicant(any(), any());
        verify(store, never()).tryLockRetention(any());
    }

    @Test
    void writesNeedCsrf() throws Exception {
        mvc.perform(post("/v1/organizations/{o}/privacy/retention-runs", ORG).with(user(as(ADMIN))))
                .andExpect(status().isForbidden());
        verify(store, never()).tryLockRetention(any());
    }

    // ---- policy -------------------------------------------------------------------------------------------

    @Test
    void defaultsApplyUntilAPolicyIsSaved() throws Exception {
        mvc.perform(get("/v1/organizations/{o}/privacy/retention-policy", ORG).with(user(as(ADMIN))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applicationDays").value(365))
                .andExpect(jsonPath("$.resumeDays").value(180))
                .andExpect(jsonPath("$.isDefault").value(true))
                .andExpect(jsonPath("$.version").value(nullValue()));
    }

    @Test
    void firstPolicyIsCreatedWithoutAVersion() throws Exception {
        when(store.insertPolicy(ORG, 400, 90, ADMIN, NOW_AT)).thenAnswer(call -> {
            when(store.findPolicy(ORG)).thenReturn(Optional.of(new PrivacyStore.PolicyRow(400, 90, 0, ADMIN, NOW_AT)));
            return true;
        });
        mvc.perform(putPolicy("{\"applicationDays\":400,\"resumeDays\":90}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applicationDays").value(400))
                .andExpect(jsonPath("$.isDefault").value(false))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.updatedBy").value(ADMIN.toString()));
    }

    @Test
    void savingWithAnOldVersionIsRefused() throws Exception {
        when(store.findPolicy(ORG)).thenReturn(Optional.of(new PrivacyStore.PolicyRow(400, 90, 2, ADMIN, NOW_AT)));
        // No version although a policy exists: someone saved one after this admin read the defaults.
        mvc.perform(putPolicy("{\"applicationDays\":300,\"resumeDays\":90}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("stale_version"));
        when(store.updatePolicy(ORG, 300, 90, 1, ADMIN, NOW_AT)).thenReturn(false);
        mvc.perform(putPolicy("{\"applicationDays\":300,\"resumeDays\":90,\"version\":1}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("stale_version"));
        verify(store, never()).insertPolicy(any(), anyInt(), anyInt(), any(), any());
    }

    @Test
    void periodsAreValidatedByField() throws Exception {
        mvc.perform(putPolicy("{\"applicationDays\":29,\"resumeDays\":1096}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[*].field", contains("applicationDays", "resumeDays")));
        mvc.perform(putPolicy("{\"resumeDays\":60}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[*].field", contains("applicationDays")));
        mvc.perform(putPolicy("{\"applicationDays\":90,\"resumeDays\":120}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].field").value("resumeDays"))
                .andExpect(jsonPath("$.fields[0].message")
                        .value("Resumes cannot be kept longer than the applications they belong to."));
        mvc.perform(putPolicy("{\"applicationDays\":\"many\",\"resumeDays\":60}"))
                .andExpect(status().isBadRequest());
        verify(store, never()).updatePolicy(any(), anyInt(), anyInt(), anyLong(), any(), any());
    }

    // ---- retention runs -----------------------------------------------------------------------------------

    @Test
    void manualRunDeletesWhatIsDueAndRecordsTheRun() throws Exception {
        when(store.findPolicy(ORG)).thenReturn(Optional.of(new PrivacyStore.PolicyRow(200, 60, 4, ADMIN, NOW_AT)));
        List<UUID> resumes = ids(2);
        List<UUID> applications = ids(3);
        List<UUID> applicants = ids(1);
        when(store.lockDueResumes(ORG, NOW_AT.minusDays(60), 3)).thenReturn(resumes);
        when(store.deleteResumes(ORG, resumes, NOW_AT.minusDays(60))).thenReturn(2);
        when(store.lockDueApplications(ORG, NOW_AT.minusDays(200), 3)).thenReturn(applications);
        when(store.countResumesOf(ORG, applications)).thenReturn(1);
        when(store.deleteApplications(ORG, applications, NOW_AT.minusDays(200))).thenReturn(3);
        when(store.lockApplicantsWithoutApplications(ORG, 3)).thenReturn(applicants);
        when(store.deleteApplicantsWithoutApplications(ORG, applicants)).thenReturn(1);

        mvc.perform(post("/v1/organizations/{o}/privacy/retention-runs", ORG).with(csrf()).with(user(as(ADMIN))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.source").value("manual"))
                .andExpect(jsonPath("$.requestedBy").value(ADMIN.toString()))
                .andExpect(jsonPath("$.dryRun").value(false))
                .andExpect(jsonPath("$.applicationsClosedBefore").value("2025-08-21T10:15:30.123456Z"))
                .andExpect(jsonPath("$.resumesClosedBefore").value("2026-01-08T10:15:30.123456Z"))
                .andExpect(jsonPath("$.deleted.applications").value(3))
                .andExpect(jsonPath("$.deleted.resumes").value(3))
                .andExpect(jsonPath("$.deleted.applicants").value(1))
                // Three applications is the batch limit, so more may be due.
                .andExpect(jsonPath("$.moreDue").value(true));
        assertThat(runs).singleElement().satisfies(run -> {
            assertThat(run.applicationDays()).isEqualTo(200);
            assertThat(run.resumeDays()).isEqualTo(60);
            assertThat(run.organizationId()).isEqualTo(ORG);
        });
    }

    @Test
    void dryRunCountsWithoutDeleting() throws Exception {
        when(store.countDueResumes(ORG, NOW_AT.minusDays(180), 4)).thenReturn(2);
        when(store.countDueApplications(ORG, NOW_AT.minusDays(365), 4)).thenReturn(1);
        when(store.countApplicantsLeftWithoutApplications(ORG, NOW_AT.minusDays(365), 4)).thenReturn(1);

        mvc.perform(post("/v1/organizations/{o}/privacy/retention-runs", ORG).with(csrf()).with(user(as(ADMIN)))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"dryRun\":true}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.deleted.resumes").value(2))
                .andExpect(jsonPath("$.deleted.applications").value(1))
                .andExpect(jsonPath("$.deleted.applicants").value(1))
                .andExpect(jsonPath("$.moreDue").value(false));
        verify(store, never()).lockDueResumes(any(), any(), anyInt());
        verify(store, never()).deleteApplications(any(), anyList(), any());
        verify(store, never()).deleteApplicantsWithoutApplications(any(), anyList());
        assertThat(runs).singleElement().satisfies(run -> assertThat(run.dryRun()).isTrue());
    }

    @Test
    void dryRunCapsCountsAtTheBatchLimit() throws Exception {
        when(store.countDueResumes(eq(ORG), any(), eq(4))).thenReturn(4);
        mvc.perform(post("/v1/organizations/{o}/privacy/retention-runs", ORG).with(csrf()).with(user(as(ADMIN)))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"dryRun\":true}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.deleted.resumes").value(3))
                .andExpect(jsonPath("$.moreDue").value(true));
    }

    @Test
    void secondRunWhileOneHoldsTheLockIsRefused() throws Exception {
        when(store.tryLockRetention(ORG)).thenReturn(false);
        mvc.perform(post("/v1/organizations/{o}/privacy/retention-runs", ORG).with(csrf()).with(user(as(ADMIN))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("retention_run_in_progress"));
        verify(store, never()).lockDueResumes(any(), any(), anyInt());
        assertThat(runs).isEmpty();
    }

    @Test
    void scheduledRunHasNoRequester() throws Exception {
        PrivacyService service = new PrivacyService(new OrganizationAccess(memberships), store,
                Clock.fixed(NOW, ZoneOffset.UTC), 365, 180, 10);
        assertThat(service.runScheduled(ORG)).hasValueSatisfying(run -> {
            assertThat(run.source()).isEqualTo("scheduled");
            assertThat(run.requestedBy()).isNull();
        });
        when(store.tryLockRetention(ORG)).thenReturn(false);
        assertThat(service.runScheduled(ORG)).isEmpty();
    }

    @Test
    void listsRecentRuns() throws Exception {
        when(store.recentRuns(ORG, 50)).thenReturn(List.of(new PrivacyStore.RunRow(UUID.randomUUID(), ORG,
                "scheduled", null, false, 365, 180, NOW_AT.minusDays(365), NOW_AT.minusDays(180), 1, 2, 0, false,
                NOW_AT, NOW_AT)));
        mvc.perform(get("/v1/organizations/{o}/privacy/retention-runs", ORG).with(user(as(ADMIN))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].source").value("scheduled"))
                .andExpect(jsonPath("$.items[0].deleted.resumes").value(2));
    }

    @Test
    void invalidDefaultsStopStartup() {
        OrganizationAccess access = new OrganizationAccess(memberships);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new PrivacyService(access, store, clock, 90, 120, 10))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new PrivacyService(access, store, clock, 365, 180, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---- erasure ------------------------------------------------------------------------------------------

    @Test
    void erasesTheApplicantAndRecordsCountsOnly() throws Exception {
        when(store.findErasure(ORG, APPLICANT)).thenReturn(Optional.empty());
        when(store.lockApplicant(ORG, APPLICANT)).thenReturn(true);
        when(store.countForErasure(ORG, APPLICANT, OffsetDateTime.parse("2026-03-09T00:00Z")))
                .thenReturn(new PrivacyStore.ErasureCounts(2, 1, 3, 4, 1, 850));

        mvc.perform(erase(ADMIN, "{\"reason\":\"applicant_request\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.applicantId").value(APPLICANT.toString()))
                .andExpect(jsonPath("$.reason").value("applicant_request"))
                .andExpect(jsonPath("$.erasedBy").value(ADMIN.toString()))
                .andExpect(jsonPath("$.deleted.applications").value(2))
                .andExpect(jsonPath("$.deleted.resumes").value(1))
                .andExpect(jsonPath("$.deleted.interviews").value(3))
                .andExpect(jsonPath("$.deleted.scorecards").value(4))
                .andExpect(jsonPath("$.deleted.summaries").value(1))
                .andExpect(jsonPath("$.summaryTokensToday").doesNotExist());
        verify(store).deleteApplicant(ORG, APPLICANT);
        ArgumentCaptor<PrivacyStore.ErasureRow> row = ArgumentCaptor.forClass(PrivacyStore.ErasureRow.class);
        verify(store).insertErasure(row.capture());
        assertThat(row.getValue().summaryTokensToday()).isEqualTo(850);
        assertThat(row.getValue().erasedAt()).isEqualTo(NOW_AT);
    }

    @Test
    void erasingTwiceReturnsTheFirstRecord() throws Exception {
        PrivacyStore.ErasureRow earlier = new PrivacyStore.ErasureRow(UUID.randomUUID(), ORG, APPLICANT,
                "duplicate", ADMIN, NOW_AT.minusHours(1), 1, 0, 0, 0, 0, 0);
        when(store.findErasure(ORG, APPLICANT)).thenReturn(Optional.of(earlier));
        mvc.perform(erase(ADMIN, "{\"reason\":\"applicant_request\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(earlier.id().toString()))
                .andExpect(jsonPath("$.reason").value("duplicate"));
        verify(store, never()).lockApplicant(any(), any());
        verify(store, never()).deleteApplicant(any(), any());
    }

    @Test
    void concurrentErasureThatWonTheLockIsReplayed() throws Exception {
        PrivacyStore.ErasureRow winner = new PrivacyStore.ErasureRow(UUID.randomUUID(), ORG, APPLICANT,
                "applicant_request", ADMIN, NOW_AT, 1, 1, 0, 0, 0, 0);
        when(store.findErasure(ORG, APPLICANT)).thenReturn(Optional.empty(), Optional.of(winner));
        when(store.lockApplicant(ORG, APPLICANT)).thenReturn(false);
        mvc.perform(erase(ADMIN, "{\"reason\":\"applicant_request\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(winner.id().toString()));
        verify(store, never()).deleteApplicant(any(), any());
    }

    @Test
    void unknownApplicantIsNotFound() throws Exception {
        when(store.findErasure(ORG, APPLICANT)).thenReturn(Optional.empty());
        when(store.lockApplicant(ORG, APPLICANT)).thenReturn(false);
        mvc.perform(erase(ADMIN, "{\"reason\":\"applicant_request\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("not_found"))
                .andExpect(jsonPath("$.message").value("Applicant not found."));
    }

    @Test
    void erasureNeedsAKnownReason() throws Exception {
        for (String body : List.of("{}", "{\"reason\":\"because\"}", "{\"reason\":\"\"}")) {
            mvc.perform(erase(ADMIN, body))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.fields[0].field").value("reason"));
        }
        mvc.perform(post("/v1/organizations/{o}/applicants/{a}/erasure", ORG, APPLICANT).with(csrf())
                        .with(user(as(ADMIN))))
                .andExpect(status().isUnprocessableEntity());
        verify(store, never()).findErasure(any(), any());
        verify(store, never()).deleteApplicant(any(), any());
    }

    // ---- helpers ------------------------------------------------------------------------------------------

    private static List<UUID> ids(int count) {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ids.add(UUID.randomUUID());
        }
        return ids;
    }

    private org.springframework.test.web.servlet.RequestBuilder putPolicy(String body) {
        return put("/v1/organizations/{o}/privacy/retention-policy", ORG).with(csrf()).with(user(as(ADMIN)))
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private org.springframework.test.web.servlet.RequestBuilder erase(UUID actor, String body) {
        return post("/v1/organizations/{o}/applicants/{a}/erasure", ORG, APPLICANT).with(csrf())
                .with(user(as(actor))).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static AppUserDetails as(UUID id) {
        return new AppUserDetails(id, "someone@example.org", "Someone", null, true);
    }
}
