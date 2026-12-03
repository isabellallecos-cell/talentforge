package com.talentforge.api.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.talentforge.api.access.OrganizationAccess;
import com.talentforge.api.identity.AppUserDetails;
import com.talentforge.api.identity.MembershipRepository;
import com.talentforge.api.identity.Role;
import com.talentforge.api.posting.JobPosting;
import com.talentforge.api.posting.JobPostingRepository;
import com.talentforge.api.posting.PostingStatus;
import com.talentforge.api.security.SecurityConfig;
import com.talentforge.api.web.ApiExceptionHandler;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Limit;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP contract of the pipeline board through the real service and access checks; repositories are fakes. */
@WebMvcTest(PipelineBoardController.class)
@Import({SecurityConfig.class, ApiExceptionHandler.class, OrganizationAccess.class, PipelineBoardService.class})
class PipelineBoardControllerTest {

    private static final UUID ORG = UUID.fromString("00000000-0000-4000-8000-0000000000aa");
    private static final UUID OTHER_ORG = UUID.fromString("00000000-0000-4000-8000-0000000000bb");
    private static final UUID RECRUITER = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID MANAGER = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID INTERVIEWER = UUID.fromString("00000000-0000-4000-8000-000000000005");
    private static final UUID POSTING = UUID.fromString("00000000-0000-4000-8000-00000000d001");
    private static final OffsetDateTime T0 = OffsetDateTime.of(2026, 3, 1, 8, 0, 0, 0, ZoneOffset.UTC);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private UserDetailsService userDetailsService;

    @MockitoBean
    private MembershipRepository memberships;

    @MockitoBean
    private JobPostingRepository postings;

    @MockitoBean
    private ApplicationRepository applications;

    @MockitoBean
    private ApplicantRepository applicants;

    private final List<Application> stored = new ArrayList<>();
    private final Map<UUID, Applicant> people = new java.util.HashMap<>();

    @BeforeEach
    void setUp() throws Exception {
        Map<UUID, Role> roles = Map.of(RECRUITER, Role.RECRUITER, MANAGER, Role.HIRING_MANAGER,
                INTERVIEWER, Role.INTERVIEWER);
        when(memberships.findRole(any(), any())).thenAnswer(call -> ORG.equals(call.getArgument(0))
                ? Optional.ofNullable(roles.get(call.<UUID>getArgument(1)))
                : Optional.empty());

        JobPosting posting = newInstance(JobPosting.class);
        ReflectionTestUtils.setField(posting, "id", POSTING);
        ReflectionTestUtils.setField(posting, "organizationId", ORG);
        ReflectionTestUtils.setField(posting, "title", "Platform Engineer");
        ReflectionTestUtils.setField(posting, "status", PostingStatus.OPEN);
        when(postings.findByOrganizationIdAndId(any(), any())).thenAnswer(call ->
                ORG.equals(call.getArgument(0)) && POSTING.equals(call.getArgument(1))
                        ? Optional.of(posting)
                        : Optional.empty());

        add(1, "Ada Synthetic", ApplicationStage.SCREENING, 30);
        add(2, "Grace Example", ApplicationStage.SUBMITTED, 10);
        add(3, "Linus Fixture", ApplicationStage.SUBMITTED, 20);
        add(4, "Mary Sample", ApplicationStage.HIRED, 5);

        when(applications.countByStage(any(), any())).thenAnswer(call -> {
            if (!ORG.equals(call.getArgument(0))) {
                return List.of();
            }
            return stored.stream()
                    .collect(Collectors.groupingBy(Application::getStage, Collectors.counting()))
                    .entrySet().stream()
                    .map(e -> (ApplicationRepository.StageCount) new ApplicationRepository.StageCount() {
                        public ApplicationStage getStage() {
                            return e.getKey();
                        }

                        public long getTotal() {
                            return e.getValue();
                        }
                    })
                    .toList();
        });
        when(applications.findByOrganizationIdAndJobPostingIdOrderByStageChangedAtAscIdAsc(any(), any(), any()))
                .thenAnswer(call -> sorted(stored, call.getArgument(2)));
        when(applications.findByOrganizationIdAndJobPostingIdAndStageOrderByStageChangedAtAscIdAsc(any(), any(),
                any(), any()))
                .thenAnswer(call -> sorted(stored.stream()
                        .filter(a -> a.getStage() == call.getArgument(2)).toList(), call.getArgument(3)));
        when(applicants.findAllById(anyCollection())).thenAnswer(call -> {
            List<Applicant> found = new ArrayList<>();
            for (Object id : call.<Iterable<?>>getArgument(0)) {
                Applicant person = people.get(id);
                if (person != null) {
                    found.add(person);
                }
            }
            return found;
        });
    }

    private void add(int n, String name, ApplicationStage stage, int minutesAfterStart) throws Exception {
        UUID applicantId = UUID.fromString("00000000-0000-4000-8000-00000000c00" + n);
        Applicant person = newInstance(Applicant.class);
        ReflectionTestUtils.setField(person, "id", applicantId);
        ReflectionTestUtils.setField(person, "organizationId", ORG);
        ReflectionTestUtils.setField(person, "email", "person" + n + "@example.org");
        ReflectionTestUtils.setField(person, "fullName", name);
        people.put(applicantId, person);

        Application application = newInstance(Application.class);
        ReflectionTestUtils.setField(application, "id", UUID.fromString("00000000-0000-4000-8000-00000000a00" + n));
        ReflectionTestUtils.setField(application, "organizationId", ORG);
        ReflectionTestUtils.setField(application, "jobPostingId", POSTING);
        ReflectionTestUtils.setField(application, "applicantId", applicantId);
        ReflectionTestUtils.setField(application, "stage", stage);
        ReflectionTestUtils.setField(application, "stageChangedAt", T0.plusMinutes(minutesAfterStart));
        ReflectionTestUtils.setField(application, "submittedAt", T0);
        ReflectionTestUtils.setField(application, "version", (long) n);
        stored.add(application);
    }

    private static List<Application> sorted(List<Application> list, Limit limit) {
        return list.stream()
                .sorted(Comparator.comparing(Application::getStageChangedAt).thenComparing(Application::getId))
                .limit(limit.max())
                .toList();
    }

    private static <T> T newInstance(Class<T> type) throws Exception {
        var constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private static AppUserDetails as(UUID id) {
        return new AppUserDetails(id, "someone@example.org", "Someone", null, true);
    }

    @Test
    void recruiterSeesEveryStageCountAndCardsLongestInStageFirst() throws Exception {
        mvc.perform(get("/v1/organizations/{o}/jobs/{p}/applications", ORG, POSTING).with(user(as(RECRUITER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.posting.title").value("Platform Engineer"))
                .andExpect(jsonPath("$.posting.status").value("open"))
                .andExpect(jsonPath("$.counts.submitted").value(2))
                .andExpect(jsonPath("$.counts.screening").value(1))
                .andExpect(jsonPath("$.counts.interview").value(0))
                .andExpect(jsonPath("$.counts.offer").value(0))
                .andExpect(jsonPath("$.counts.hired").value(1))
                .andExpect(jsonPath("$.counts.rejected").value(0))
                .andExpect(jsonPath("$.counts.withdrawn").value(0))
                .andExpect(jsonPath("$.truncated").value(false))
                .andExpect(jsonPath("$.applications.length()").value(4))
                .andExpect(jsonPath("$.applications[0].applicant.fullName").value("Mary Sample"))
                .andExpect(jsonPath("$.applications[1].applicant.fullName").value("Grace Example"))
                .andExpect(jsonPath("$.applications[1].stage").value("submitted"))
                .andExpect(jsonPath("$.applications[1].version").value(2))
                .andExpect(jsonPath("$.applications[1].allowedStages[0]").value("screening"))
                .andExpect(jsonPath("$.applications[0].allowedStages.length()").value(0));
    }

    @Test
    void cardsCarryNoContactDetails() throws Exception {
        String body = mvc.perform(get("/v1/organizations/{o}/jobs/{p}/applications", ORG, POSTING)
                        .with(user(as(RECRUITER))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("@example.org").doesNotContain("email").doesNotContain("phone");
    }

    @Test
    void stageFilterLimitsCardsButNotCounts() throws Exception {
        mvc.perform(get("/v1/organizations/{o}/jobs/{p}/applications", ORG, POSTING).param("stage", "submitted")
                        .with(user(as(RECRUITER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applications.length()").value(2))
                .andExpect(jsonPath("$.applications[0].applicant.fullName").value("Grace Example"))
                .andExpect(jsonPath("$.applications[1].applicant.fullName").value("Linus Fixture"))
                .andExpect(jsonPath("$.counts.screening").value(1));
    }

    @Test
    void unknownStageFilterIs422() throws Exception {
        mvc.perform(get("/v1/organizations/{o}/jobs/{p}/applications", ORG, POSTING).param("stage", "Submitted")
                        .with(user(as(RECRUITER))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("validation_failed"))
                .andExpect(jsonPath("$.fields[0].field").value("stage"));
    }

    @Test
    void hiringManagerSeesTheBoardWithoutMoves() throws Exception {
        mvc.perform(get("/v1/organizations/{o}/jobs/{p}/applications", ORG, POSTING).with(user(as(MANAGER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applications.length()").value(4))
                .andExpect(jsonPath("$.applications[1].allowedStages.length()").value(0));
    }

    @Test
    void interviewerIsForbidden() throws Exception {
        mvc.perform(get("/v1/organizations/{o}/jobs/{p}/applications", ORG, POSTING)
                        .with(user(as(INTERVIEWER))))
                .andExpect(status().isForbidden());
        verify(postings, never()).findByOrganizationIdAndId(any(), any());
    }

    @Test
    void otherOrganizationAndUnknownPostingAre404() throws Exception {
        mvc.perform(get("/v1/organizations/{o}/jobs/{p}/applications", OTHER_ORG, POSTING)
                        .with(user(as(RECRUITER))))
                .andExpect(status().isNotFound());
        mvc.perform(get("/v1/organizations/{o}/jobs/{p}/applications", ORG, UUID.randomUUID())
                        .with(user(as(RECRUITER))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("not_found"));
    }

    @Test
    void anonymousCallerIs401() throws Exception {
        mvc.perform(get("/v1/organizations/{o}/jobs/{p}/applications", ORG, POSTING))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void boardAsksForOneMoreThanItShowsToDetectTruncation() throws Exception {
        mvc.perform(get("/v1/organizations/{o}/jobs/{p}/applications", ORG, POSTING).with(user(as(RECRUITER))))
                .andExpect(status().isOk());
        ArgumentCaptor<Limit> limit = ArgumentCaptor.forClass(Limit.class);
        verify(applications).findByOrganizationIdAndJobPostingIdOrderByStageChangedAtAscIdAsc(eq(ORG), eq(POSTING),
                limit.capture());
        assertThat(limit.getValue().max()).isEqualTo(PipelineBoardService.MAX_CARDS + 1);
    }
}
