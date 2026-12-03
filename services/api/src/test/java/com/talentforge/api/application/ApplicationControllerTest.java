package com.talentforge.api.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.talentforge.api.access.OrganizationAccess;
import com.talentforge.api.identity.AppUserDetails;
import com.talentforge.api.identity.MembershipRepository;
import com.talentforge.api.identity.Role;
import com.talentforge.api.identity.UserAccount;
import com.talentforge.api.identity.UserAccountRepository;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * HTTP contract of the stage API through the real {@link ApplicationService}
 * and {@link OrganizationAccess}; repositories are replaced by in-memory fakes.
 */
@WebMvcTest(ApplicationController.class)
@Import({SecurityConfig.class, ApiExceptionHandler.class, OrganizationAccess.class, ApplicationService.class,
        ApplicationControllerTest.FixedClock.class})
class ApplicationControllerTest {

    private static final UUID ORG = UUID.fromString("00000000-0000-4000-8000-0000000000aa");
    private static final UUID OTHER_ORG = UUID.fromString("00000000-0000-4000-8000-0000000000bb");
    private static final UUID RECRUITER = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID MANAGER = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID INTERVIEWER = UUID.fromString("00000000-0000-4000-8000-000000000005");
    private static final UUID ADMIN = UUID.fromString("00000000-0000-4000-8000-000000000009");
    private static final UUID APPLICATION = UUID.fromString("00000000-0000-4000-8000-00000000a001");
    private static final UUID APPLICANT = UUID.fromString("00000000-0000-4000-8000-00000000c001");
    private static final UUID POSTING = UUID.fromString("00000000-0000-4000-8000-00000000d001");
    private static final Instant NOW = Instant.parse("2026-03-09T10:15:30.123456789Z");
    private static final OffsetDateTime SUBMITTED_AT = OffsetDateTime.of(2026, 3, 1, 8, 0, 0, 0, ZoneOffset.UTC);

    @TestConfiguration
    static class FixedClock {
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
    private UserAccountRepository users;

    @MockitoBean
    private ApplicationRepository applications;

    @MockitoBean
    private ApplicantRepository applicants;

    @MockitoBean
    private StageTransitionRepository transitions;

    private Application application;
    private final List<StageTransition> recorded = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        Map<UUID, Role> roles = Map.of(RECRUITER, Role.RECRUITER, MANAGER, Role.HIRING_MANAGER,
                INTERVIEWER, Role.INTERVIEWER, ADMIN, Role.ADMIN);
        when(memberships.findRole(any(), any())).thenAnswer(call -> ORG.equals(call.getArgument(0))
                ? Optional.ofNullable(roles.get(call.<UUID>getArgument(1)))
                : Optional.empty());
        when(users.findAllById(anyCollection())).thenAnswer(call -> {
            List<UserAccount> found = new ArrayList<>();
            for (Object id : call.<Iterable<?>>getArgument(0)) {
                UserAccount account = new UserAccount(id + "@example.org", "Name " + id.toString().substring(34), "x");
                ReflectionTestUtils.setField(account, "id", id);
                found.add(account);
            }
            return found;
        });

        application = newInstance(Application.class);
        ReflectionTestUtils.setField(application, "id", APPLICATION);
        ReflectionTestUtils.setField(application, "organizationId", ORG);
        ReflectionTestUtils.setField(application, "jobPostingId", POSTING);
        ReflectionTestUtils.setField(application, "applicantId", APPLICANT);
        ReflectionTestUtils.setField(application, "stage", ApplicationStage.SUBMITTED);
        ReflectionTestUtils.setField(application, "stageChangedAt", SUBMITTED_AT);
        ReflectionTestUtils.setField(application, "source", "careers_site");
        ReflectionTestUtils.setField(application, "consentedAt", SUBMITTED_AT);
        ReflectionTestUtils.setField(application, "submittedAt", SUBMITTED_AT);
        ReflectionTestUtils.setField(application, "updatedAt", SUBMITTED_AT);
        ReflectionTestUtils.setField(application, "version", 0L);
        when(applications.findByOrganizationIdAndId(any(), any())).thenAnswer(call ->
                ORG.equals(call.getArgument(0)) && APPLICATION.equals(call.getArgument(1))
                        ? Optional.of(application)
                        : Optional.empty());
        // Mimics JPA's @Version: every save bumps the version.
        when(applications.saveAndFlush(any(Application.class))).thenAnswer(call -> {
            Application saved = call.getArgument(0);
            ReflectionTestUtils.setField(saved, "version", saved.getVersion() + 1);
            return saved;
        });

        Applicant applicant = newInstance(Applicant.class);
        ReflectionTestUtils.setField(applicant, "id", APPLICANT);
        ReflectionTestUtils.setField(applicant, "organizationId", ORG);
        ReflectionTestUtils.setField(applicant, "email", "ada.synthetic@example.org");
        ReflectionTestUtils.setField(applicant, "fullName", "Ada Synthetic");
        when(applicants.findById(APPLICANT)).thenReturn(Optional.of(applicant));

        when(transitions.save(any(StageTransition.class))).thenAnswer(call -> {
            recorded.add(call.getArgument(0));
            return call.getArgument(0);
        });
        when(transitions.findByOrganizationIdAndApplicationIdOrderByVersionAsc(ORG, APPLICATION))
                .thenAnswer(call -> List.copyOf(recorded));
    }

    private static <T> T newInstance(Class<T> type) throws Exception {
        var constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private static AppUserDetails as(UUID id) {
        return new AppUserDetails(id, "someone@example.org", "Someone", null, true);
    }

    private ResultActions move(UUID actor, String stage, long version, String reason) throws Exception {
        String body = reason == null
                ? "{\"stage\": \"%s\", \"version\": %d}".formatted(stage, version)
                : "{\"stage\": \"%s\", \"version\": %d, \"reason\": \"%s\"}".formatted(stage, version, reason);
        return mvc.perform(post("/v1/organizations/{o}/applications/{a}/stage", ORG, APPLICATION)
                .with(csrf()).with(user(as(actor)))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    void recruiterSeesTheApplicationWithItsNextStages() throws Exception {
        mvc.perform(get("/v1/organizations/{o}/applications/{a}", ORG, APPLICATION).with(user(as(RECRUITER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stage").value("submitted"))
                .andExpect(jsonPath("$.applicant.fullName").value("Ada Synthetic"))
                .andExpect(jsonPath("$.jobPostingId").value(POSTING.toString()))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.allowedStages.length()").value(3))
                .andExpect(jsonPath("$.allowedStages[0]").value("screening"))
                .andExpect(jsonPath("$.allowedStages[1]").value("rejected"))
                .andExpect(jsonPath("$.allowedStages[2]").value("withdrawn"));
    }

    @Test
    void hiringManagerCanReadButNotMove() throws Exception {
        mvc.perform(get("/v1/organizations/{o}/applications/{a}", ORG, APPLICATION).with(user(as(MANAGER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowedStages.length()").value(0));
        move(MANAGER, "screening", 0, null)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("forbidden"));
        verify(applications, never()).saveAndFlush(any());
    }

    @Test
    void interviewersCannotSeeApplications() throws Exception {
        mvc.perform(get("/v1/organizations/{o}/applications/{a}", ORG, APPLICATION).with(user(as(INTERVIEWER))))
                .andExpect(status().isForbidden());
    }

    @Test
    void otherOrganizationsAndUnknownApplicationsAre404() throws Exception {
        mvc.perform(get("/v1/organizations/{o}/applications/{a}", OTHER_ORG, APPLICATION).with(user(as(RECRUITER))))
                .andExpect(status().isNotFound());
        mvc.perform(get("/v1/organizations/{o}/applications/{a}", ORG, UUID.randomUUID()).with(user(as(RECRUITER))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Application not found."));
    }

    @Test
    void movingForwardRecordsActorVersionAndTime() throws Exception {
        move(RECRUITER, "screening", 0, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stage").value("screening"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.stageChangedAt").value("2026-03-09T10:15:30.123456Z"))
                .andExpect(jsonPath("$.allowedStages[0]").value("interview"));
        move(RECRUITER, "interview", 1, "  Strong portfolio  ")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));

        assertThat(recorded).hasSize(2);
        StageTransition second = recorded.get(1);
        assertThat(second.getFromStage()).isEqualTo(ApplicationStage.SCREENING);
        assertThat(second.getToStage()).isEqualTo(ApplicationStage.INTERVIEW);
        assertThat(second.getActorId()).isEqualTo(RECRUITER);
        assertThat(second.getReason()).isEqualTo("Strong portfolio");
        assertThat(second.getVersion()).isEqualTo(2);

        mvc.perform(get("/v1/organizations/{o}/applications/{a}/stage-transitions", ORG, APPLICATION)
                        .with(user(as(MANAGER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].fromStage").value("submitted"))
                .andExpect(jsonPath("$[0].toStage").value("screening"))
                .andExpect(jsonPath("$[0].reason").doesNotExist())
                .andExpect(jsonPath("$[0].actor.id").value(RECRUITER.toString()))
                .andExpect(jsonPath("$[0].actor.displayName").value("Name 01"))
                .andExpect(jsonPath("$[1].reason").value("Strong portfolio"))
                .andExpect(jsonPath("$[1].version").value(2));
    }

    @Test
    void skippingStagesIsAConflict() throws Exception {
        move(RECRUITER, "offer", 0, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("invalid_transition"))
                .andExpect(jsonPath("$.message").value("Cannot move an application from submitted to offer."));
        move(RECRUITER, "submitted", 0, "again")
                .andExpect(status().isConflict());
        assertThat(recorded).isEmpty();
    }

    @Test
    void rejectingNeedsAReason() throws Exception {
        move(RECRUITER, "rejected", 0, "   ")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].field").value("reason"));
        move(ADMIN, "rejected", 0, "Role requires on-site work")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stage").value("rejected"))
                .andExpect(jsonPath("$.allowedStages[0]").value("screening"));
        move(ADMIN, "screening", 1, null)
                .andExpect(status().isUnprocessableEntity());
        move(ADMIN, "screening", 1, "Location requirement relaxed")
                .andExpect(status().isOk());
        assertThat(recorded).extracting(StageTransition::getToStage)
                .containsExactly(ApplicationStage.REJECTED, ApplicationStage.SCREENING);
    }

    @Test
    void staleVersionIsAConflictAndChangesNothing() throws Exception {
        move(RECRUITER, "screening", 0, null).andExpect(status().isOk());
        move(RECRUITER, "rejected", 0, "Not a fit")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("stale_version"));
        assertThat(application.getStage()).isEqualTo(ApplicationStage.SCREENING);
        assertThat(recorded).hasSize(1);
    }

    @Test
    void concurrentWriteDetectedAtFlushIsAStaleVersion() throws Exception {
        when(applications.saveAndFlush(any(Application.class)))
                .thenThrow(new ObjectOptimisticLockingFailureException(Application.class, APPLICATION));
        move(RECRUITER, "screening", 0, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("stale_version"));
        assertThat(recorded).isEmpty();
    }

    @Test
    void unknownStageAndMissingVersionAreValidationErrors() throws Exception {
        move(RECRUITER, "Screening", 0, null)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].field").value("stage"))
                .andExpect(jsonPath("$.fields[0].message").value(
                        "must be one of submitted, screening, interview, offer, hired, rejected, withdrawn"));
        mvc.perform(post("/v1/organizations/{o}/applications/{a}/stage", ORG, APPLICATION)
                        .with(csrf()).with(user(as(RECRUITER)))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"stage\": \"screening\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].field").value("version"));
        String longReason = "x".repeat(2001);
        move(RECRUITER, "rejected", 0, longReason)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].field").value("reason"));
    }

    @Test
    void finalStagesOfferNoMoves() throws Exception {
        ReflectionTestUtils.setField(application, "stage", ApplicationStage.HIRED);
        mvc.perform(get("/v1/organizations/{o}/applications/{a}", ORG, APPLICATION).with(user(as(ADMIN))))
                .andExpect(jsonPath("$.allowedStages.length()").value(0));
        move(ADMIN, "withdrawn", 0, "Changed mind")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("invalid_transition"));
    }

    @Test
    void movingNeedsCsrfAndASession() throws Exception {
        mvc.perform(post("/v1/organizations/{o}/applications/{a}/stage", ORG, APPLICATION)
                        .with(user(as(RECRUITER))).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stage\": \"screening\", \"version\": 0}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/v1/organizations/{o}/applications/{a}/stage", ORG, APPLICATION)
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stage\": \"screening\", \"version\": 0}"))
                .andExpect(status().isUnauthorized());
        verify(applications, never()).saveAndFlush(any());
    }
}
