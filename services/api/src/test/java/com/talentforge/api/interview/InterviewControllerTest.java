package com.talentforge.api.interview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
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
import com.talentforge.api.application.Applicant;
import com.talentforge.api.application.ApplicantRepository;
import com.talentforge.api.application.Application;
import com.talentforge.api.application.ApplicationRepository;
import com.talentforge.api.application.ApplicationStage;
import com.talentforge.api.identity.AppUserDetails;
import com.talentforge.api.identity.MembershipRepository;
import com.talentforge.api.identity.Role;
import com.talentforge.api.identity.UserAccount;
import com.talentforge.api.identity.UserAccountRepository;
import com.talentforge.api.posting.JobPosting;
import com.talentforge.api.posting.JobPostingRepository;
import com.talentforge.api.security.SecurityConfig;
import com.talentforge.api.web.ApiExceptionHandler;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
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
import org.springframework.data.domain.Limit;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * HTTP contract of interview scheduling through the real
 * {@link InterviewService} and {@link OrganizationAccess}; repositories are
 * in-memory fakes.
 */
@WebMvcTest(InterviewController.class)
@Import({SecurityConfig.class, ApiExceptionHandler.class, OrganizationAccess.class, InterviewService.class,
        InterviewControllerTest.FixedClock.class})
class InterviewControllerTest {

    private static final UUID ORG = UUID.fromString("00000000-0000-4000-8000-0000000000aa");
    private static final UUID OTHER_ORG = UUID.fromString("00000000-0000-4000-8000-0000000000bb");
    private static final UUID RECRUITER = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID MANAGER = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID INTERVIEWER = UUID.fromString("00000000-0000-4000-8000-000000000005");
    private static final UUID INTERVIEWER_2 = UUID.fromString("00000000-0000-4000-8000-000000000006");
    private static final UUID ADMIN = UUID.fromString("00000000-0000-4000-8000-000000000009");
    private static final UUID STRANGER = UUID.fromString("00000000-0000-4000-8000-000000000077");
    private static final UUID APPLICATION = UUID.fromString("00000000-0000-4000-8000-00000000a001");
    private static final UUID APPLICANT = UUID.fromString("00000000-0000-4000-8000-00000000c001");
    private static final UUID POSTING = UUID.fromString("00000000-0000-4000-8000-00000000d001");
    /** Monday 9 March 2026, 10:15:30 UTC — before Madrid's switch to summer time on 29 March. */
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
    private JobPostingRepository postings;

    @MockitoBean
    private InterviewRepository interviews;

    @MockitoBean
    private SchedulingLocks locks;

    private Application application;
    private final Map<UUID, Interview> stored = new LinkedHashMap<>();

    @BeforeEach
    void setUp() throws Exception {
        Map<UUID, Role> roles = Map.of(RECRUITER, Role.RECRUITER, MANAGER, Role.HIRING_MANAGER,
                INTERVIEWER, Role.INTERVIEWER, INTERVIEWER_2, Role.INTERVIEWER, ADMIN, Role.ADMIN);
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
        ReflectionTestUtils.setField(application, "stage", ApplicationStage.INTERVIEW);
        ReflectionTestUtils.setField(application, "stageChangedAt", SUBMITTED_AT);
        ReflectionTestUtils.setField(application, "version", 2L);
        when(applications.findByOrganizationIdAndId(any(), any())).thenAnswer(call ->
                ORG.equals(call.getArgument(0)) && APPLICATION.equals(call.getArgument(1))
                        ? Optional.of(application)
                        : Optional.empty());
        when(applications.existsByOrganizationIdAndId(ORG, APPLICATION)).thenReturn(true);
        when(applications.findAllById(anyCollection())).thenAnswer(call -> List.of(application));

        Applicant applicant = newInstance(Applicant.class);
        ReflectionTestUtils.setField(applicant, "id", APPLICANT);
        ReflectionTestUtils.setField(applicant, "organizationId", ORG);
        ReflectionTestUtils.setField(applicant, "email", "ada.synthetic@example.org");
        ReflectionTestUtils.setField(applicant, "fullName", "Ada Synthetic");
        ReflectionTestUtils.setField(applicant, "phone", "+34 600 000 000");
        when(applicants.findAllById(anyCollection())).thenReturn(List.of(applicant));

        JobPosting posting = newInstance(JobPosting.class);
        ReflectionTestUtils.setField(posting, "id", POSTING);
        ReflectionTestUtils.setField(posting, "organizationId", ORG);
        ReflectionTestUtils.setField(posting, "title", "Backend Engineer (synthetic)");
        when(postings.findAllById(anyCollection())).thenReturn(List.of(posting));

        when(interviews.save(any(Interview.class))).thenAnswer(call -> {
            Interview saved = call.getArgument(0);
            if (saved.getVersion() == null) {
                ReflectionTestUtils.setField(saved, "version", 0L);
            }
            stored.put(saved.getId(), saved);
            return saved;
        });
        // Mimics JPA's @Version: every update bumps the version.
        when(interviews.saveAndFlush(any(Interview.class))).thenAnswer(call -> {
            Interview saved = call.getArgument(0);
            ReflectionTestUtils.setField(saved, "version", saved.getVersion() + 1);
            return saved;
        });
        when(interviews.findByOrganizationIdAndId(any(), any())).thenAnswer(call ->
                ORG.equals(call.getArgument(0))
                        ? Optional.ofNullable(stored.get(call.<UUID>getArgument(1)))
                        : Optional.empty());
        when(interviews.findByOrganizationIdAndApplicationIdOrderByStartsAtAscIdAsc(ORG, APPLICATION))
                .thenAnswer(call -> stored.values().stream()
                        .sorted(Comparator.comparing(Interview::getStartsAt)).toList());
        when(interviews.findUpcomingForInterviewer(eq(ORG), any(), any(), any(Limit.class))).thenAnswer(call -> {
            UUID user = call.getArgument(1);
            OffsetDateTime now = call.getArgument(2);
            return stored.values().stream()
                    .filter(i -> i.isAssigned(user) && i.getStatus() == InterviewStatus.SCHEDULED
                            && i.getEndsAt().isAfter(now))
                    .sorted(Comparator.comparing(Interview::getStartsAt))
                    .toList();
        });
        when(interviews.findOverlappingForInterviewers(eq(ORG), anyCollection(), any(), any())).thenAnswer(call -> {
            java.util.Collection<UUID> users = call.getArgument(1);
            return stored.values().stream()
                    .filter(i -> users.stream().anyMatch(i::isAssigned))
                    .filter(i -> overlaps(i, call.getArgument(2), call.getArgument(3)))
                    .toList();
        });
        // Every stored interview belongs to APPLICATION, i.e. to APPLICANT.
        when(interviews.findOverlappingForApplicant(eq(ORG), any(), any(), any())).thenAnswer(call ->
                APPLICANT.equals(call.getArgument(1))
                        ? stored.values().stream()
                                .filter(i -> overlaps(i, call.getArgument(2), call.getArgument(3))).toList()
                        : List.of());
    }

    private static boolean overlaps(Interview i, OffsetDateTime start, OffsetDateTime end) {
        return i.getStatus() == InterviewStatus.SCHEDULED && i.getStartsAt().isBefore(end)
                && i.getEndsAt().isAfter(start);
    }

    private static <T> T newInstance(Class<T> type) throws Exception {
        var constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private static AppUserDetails as(UUID id) {
        return new AppUserDetails(id, "someone@example.org", "Someone", null, true);
    }

    private static String body(String startsAt, String timeZone, int minutes, UUID... interviewers) {
        String ids = String.join(", ", java.util.Arrays.stream(interviewers).map(id -> "\"" + id + "\"").toList());
        return """
                {"title": "Technical interview", "format": "video", "location": "https://meet.example.test/abc",
                 "startsAt": "%s", "timeZone": "%s", "durationMinutes": %d, "interviewerIds": [%s]}
                """.formatted(startsAt, timeZone, minutes, ids);
    }

    private ResultActions schedule(UUID actor, String json) throws Exception {
        return mvc.perform(post("/v1/organizations/{o}/applications/{a}/interviews", ORG, APPLICATION)
                .with(csrf()).with(user(as(actor)))
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions cancel(UUID actor, UUID interview, long version, String reason) throws Exception {
        return mvc.perform(post("/v1/organizations/{o}/interviews/{i}/cancel", ORG, interview)
                .with(csrf()).with(user(as(actor)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"%s\", \"version\": %d}".formatted(reason, version)));
    }

    private UUID scheduled() {
        return stored.keySet().iterator().next();
    }

    @Test
    void recruiterSchedulesInLocalTimeAndGetsBothUtcAndLocalTimes() throws Exception {
        schedule(RECRUITER, body("2026-03-16T14:30", "Europe/Madrid", 60, INTERVIEWER, INTERVIEWER_2))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.startsAt").value("2026-03-16T13:30:00Z"))
                .andExpect(jsonPath("$.endsAt").value("2026-03-16T14:30:00Z"))
                .andExpect(jsonPath("$.localStart").value("2026-03-16T14:30:00"))
                .andExpect(jsonPath("$.localEnd").value("2026-03-16T15:30:00"))
                .andExpect(jsonPath("$.timeZone").value("Europe/Madrid"))
                .andExpect(jsonPath("$.durationMinutes").value(60))
                .andExpect(jsonPath("$.status").value("scheduled"))
                .andExpect(jsonPath("$.format").value("video"))
                .andExpect(jsonPath("$.candidate.applicationId").value(APPLICATION.toString()))
                .andExpect(jsonPath("$.candidate.fullName").value("Ada Synthetic"))
                .andExpect(jsonPath("$.candidate.email").doesNotExist())
                .andExpect(jsonPath("$.jobTitle").value("Backend Engineer (synthetic)"))
                .andExpect(jsonPath("$.interviewers.length()").value(2))
                .andExpect(jsonPath("$.interviewers[0].id").value(INTERVIEWER.toString()))
                .andExpect(jsonPath("$.createdBy.id").value(RECRUITER.toString()))
                .andExpect(jsonPath("$.createdAt").value("2026-03-09T10:15:30.123456Z"))
                .andExpect(jsonPath("$.cancellation").doesNotExist())
                .andExpect(jsonPath("$.version").value(0));
        Interview interview = stored.values().iterator().next();
        assertThat(interview.getOrganizationId()).isEqualTo(ORG);
        assertThat(interview.getCreatedBy()).isEqualTo(RECRUITER);
    }

    @Test
    void anInterviewAcrossTheSpringClockChangeKeepsItsRealDuration() throws Exception {
        // Madrid moves from UTC+1 to UTC+2 at 02:00 local on 29 March 2026.
        schedule(ADMIN, body("2026-03-29T01:30", "Europe/Madrid", 60, INTERVIEWER))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.startsAt").value("2026-03-29T00:30:00Z"))
                .andExpect(jsonPath("$.endsAt").value("2026-03-29T01:30:00Z"))
                .andExpect(jsonPath("$.localEnd").value("2026-03-29T03:30:00"))
                .andExpect(jsonPath("$.durationMinutes").value(60));
    }

    @Test
    void localTimesThatDoNotExistOrHappenTwiceAreRefused() throws Exception {
        schedule(RECRUITER, body("2026-03-29T02:30", "Europe/Madrid", 60, INTERVIEWER))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].field").value("startsAt"))
                .andExpect(jsonPath("$.fields[0].message").value("does not exist in Europe/Madrid because the clocks"
                        + " go forward; the next valid time is 2026-03-29T03:30"));
        schedule(RECRUITER, body("2026-10-25T02:30", "Europe/Madrid", 60, INTERVIEWER))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].message").value("happens twice in Europe/Madrid because the clocks"
                        + " go back (+02:00 and +01:00); choose a time outside the change"));
        assertThat(stored).isEmpty();
    }

    @Test
    void pastFarFutureAndMalformedTimesAreRefused() throws Exception {
        schedule(RECRUITER, body("2026-03-09T11:15", "Europe/Madrid", 30, INTERVIEWER))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].message").value("must be in the future"));
        schedule(RECRUITER, body("2027-03-10T09:00", "Europe/Madrid", 30, INTERVIEWER))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].message").value("must be within the next 365 days"));
        schedule(RECRUITER, body("2026-03-16T14:30+01:00", "+01:00", 30, INTERVIEWER))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields.length()").value(2))
                .andExpect(jsonPath("$.fields[0].field").value("startsAt"))
                .andExpect(jsonPath("$.fields[1].field").value("timeZone"));
        assertThat(stored).isEmpty();
    }

    @Test
    void durationFormatLocationAndInterviewersAreValidated() throws Exception {
        schedule(RECRUITER, body("2026-03-16T14:30", "Europe/Madrid", 10, INTERVIEWER))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].field").value("durationMinutes"));
        schedule(RECRUITER, body("2026-03-16T14:30", "Europe/Madrid", 481, INTERVIEWER))
                .andExpect(status().isUnprocessableEntity());
        schedule(RECRUITER, body("2026-03-16T14:30", "Europe/Madrid", 60))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].field").value("interviewerIds"));
        schedule(RECRUITER, body("2026-03-16T14:30", "Europe/Madrid", 60, INTERVIEWER, INTERVIEWER))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].message").value("must not list the same person twice"));
        schedule(RECRUITER, body("2026-03-16T14:30", "Europe/Madrid", 60, INTERVIEWER, STRANGER))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].message")
                        .value("must be members of this organization (not found: 1)"));
        schedule(RECRUITER, body("2026-03-16T14:30", "Europe/Madrid", 60, INTERVIEWER)
                        .replace("\"video\"", "\"onsite\"").replace("\"https://meet.example.test/abc\"", "\"  \""))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].field").value("location"));
        schedule(RECRUITER, body("2026-03-16T14:30", "Europe/Madrid", 60, INTERVIEWER)
                        .replace("\"video\"", "\"in person\""))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].field").value("format"));
        assertThat(stored).isEmpty();
    }

    @Test
    void onlyActiveStagesCanBeScheduled() throws Exception {
        for (ApplicationStage stage : List.of(ApplicationStage.SUBMITTED, ApplicationStage.HIRED,
                ApplicationStage.REJECTED, ApplicationStage.WITHDRAWN)) {
            ReflectionTestUtils.setField(application, "stage", stage);
            schedule(RECRUITER, body("2026-03-16T14:30", "Europe/Madrid", 60, INTERVIEWER))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("application_not_schedulable"));
        }
        assertThat(stored).isEmpty();
        ReflectionTestUtils.setField(application, "stage", ApplicationStage.SCREENING);
        schedule(RECRUITER, body("2026-03-16T14:30", "Europe/Madrid", 60, INTERVIEWER))
                .andExpect(status().isCreated());
    }

    @Test
    void onlyRecruitersAndAdminsSchedule() throws Exception {
        schedule(MANAGER, body("2026-03-16T14:30", "Europe/Madrid", 60, INTERVIEWER))
                .andExpect(status().isForbidden());
        schedule(INTERVIEWER, body("2026-03-16T14:30", "Europe/Madrid", 60, INTERVIEWER))
                .andExpect(status().isForbidden());
        mvc.perform(post("/v1/organizations/{o}/applications/{a}/interviews", OTHER_ORG, APPLICATION)
                        .with(csrf()).with(user(as(RECRUITER))).contentType(MediaType.APPLICATION_JSON)
                        .content(body("2026-03-16T14:30", "Europe/Madrid", 60, INTERVIEWER)))
                .andExpect(status().isNotFound());
        mvc.perform(post("/v1/organizations/{o}/applications/{a}/interviews", ORG, UUID.randomUUID())
                        .with(csrf()).with(user(as(RECRUITER))).contentType(MediaType.APPLICATION_JSON)
                        .content(body("2026-03-16T14:30", "Europe/Madrid", 60, INTERVIEWER)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Application not found."));
        mvc.perform(post("/v1/organizations/{o}/applications/{a}/interviews", ORG, APPLICATION)
                        .with(user(as(RECRUITER))).contentType(MediaType.APPLICATION_JSON)
                        .content(body("2026-03-16T14:30", "Europe/Madrid", 60, INTERVIEWER)))
                .andExpect(status().isForbidden());
        verify(interviews, never()).save(any());
    }

    @Test
    void staffListAnApplicationsInterviewsButInterviewersCannot() throws Exception {
        schedule(RECRUITER, body("2026-03-17T09:00", "Europe/Madrid", 45, INTERVIEWER_2)).andExpect(status().isCreated());
        schedule(RECRUITER, body("2026-03-16T16:00", "America/Bogota", 30, INTERVIEWER)).andExpect(status().isCreated());
        mvc.perform(get("/v1/organizations/{o}/applications/{a}/interviews", ORG, APPLICATION)
                        .with(user(as(MANAGER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].startsAt").value("2026-03-16T21:00:00Z"))
                .andExpect(jsonPath("$[0].timeZone").value("America/Bogota"))
                .andExpect(jsonPath("$[1].localStart").value("2026-03-17T09:00:00"));
        mvc.perform(get("/v1/organizations/{o}/applications/{a}/interviews", ORG, APPLICATION)
                        .with(user(as(INTERVIEWER))))
                .andExpect(status().isForbidden());
    }

    @Test
    void interviewersSeeOnlyTheirOwnUpcomingInterviews() throws Exception {
        schedule(RECRUITER, body("2026-03-17T09:00", "Europe/Madrid", 45, INTERVIEWER)).andExpect(status().isCreated());
        UUID mine = scheduled();
        schedule(RECRUITER, body("2026-03-18T09:00", "Europe/Madrid", 45, INTERVIEWER_2)).andExpect(status().isCreated());
        UUID theirs = stored.keySet().stream().filter(id -> !id.equals(mine)).findFirst().orElseThrow();

        mvc.perform(get("/v1/organizations/{o}/interviews/mine", ORG).with(user(as(INTERVIEWER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(mine.toString()))
                .andExpect(jsonPath("$[0].candidate.fullName").value("Ada Synthetic"));
        mvc.perform(get("/v1/organizations/{o}/interviews/{i}", ORG, mine).with(user(as(INTERVIEWER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobTitle").value("Backend Engineer (synthetic)"));
        // Someone else's interview looks exactly like an unknown one.
        mvc.perform(get("/v1/organizations/{o}/interviews/{i}", ORG, theirs).with(user(as(INTERVIEWER))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Interview not found."));
        mvc.perform(get("/v1/organizations/{o}/interviews/{i}", ORG, UUID.randomUUID()).with(user(as(INTERVIEWER))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Interview not found."));
        mvc.perform(get("/v1/organizations/{o}/interviews/{i}", ORG, theirs).with(user(as(MANAGER))))
                .andExpect(status().isOk());
        mvc.perform(get("/v1/organizations/{o}/interviews/{i}", OTHER_ORG, mine).with(user(as(INTERVIEWER))))
                .andExpect(status().isNotFound());
        mvc.perform(get("/v1/organizations/{o}/interviews/mine", OTHER_ORG).with(user(as(INTERVIEWER))))
                .andExpect(status().isNotFound());
    }

    @Test
    void mineCanIncludeRecentlyEndedInterviewsForFeedback() throws Exception {
        // NOW is 2026-03-09T10:15:30Z; this one ended on 2026-03-05 at 08:45 UTC.
        schedule(RECRUITER, body("2026-03-17T09:00", "Europe/Madrid", 45, INTERVIEWER)).andExpect(status().isCreated());
        UUID past = scheduled();
        Interview stored = this.stored.get(past);
        ReflectionTestUtils.setField(stored, "startsAt", OffsetDateTime.parse("2026-03-05T08:00:00Z"));
        ReflectionTestUtils.setField(stored, "endsAt", OffsetDateTime.parse("2026-03-05T08:45:00Z"));

        mvc.perform(get("/v1/organizations/{o}/interviews/mine", ORG).with(user(as(INTERVIEWER))))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/v1/organizations/{o}/interviews/mine", ORG).param("recentDays", "4")
                .with(user(as(INTERVIEWER))))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/v1/organizations/{o}/interviews/mine", ORG).param("recentDays", "5")
                .with(user(as(INTERVIEWER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(past.toString()));
        for (String bad : List.of("-1", "31")) {
            mvc.perform(get("/v1/organizations/{o}/interviews/mine", ORG).param("recentDays", bad)
                    .with(user(as(INTERVIEWER))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("invalid_parameter"))
                    .andExpect(jsonPath("$.message").value("Parameter 'recentDays' must be between 0 and 30."));
        }
        mvc.perform(get("/v1/organizations/{o}/interviews/mine", ORG).param("recentDays", "week")
                .with(user(as(INTERVIEWER))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_parameter"));
    }

    @Test
    void cancellingRecordsWhoWhyAndWhenAndRemovesItFromMine() throws Exception {
        schedule(RECRUITER, body("2026-03-17T09:00", "Europe/Madrid", 45, INTERVIEWER)).andExpect(status().isCreated());
        UUID id = scheduled();
        cancel(MANAGER, id, 0, "Clash").andExpect(status().isForbidden());
        cancel(INTERVIEWER, id, 0, "Clash").andExpect(status().isForbidden());
        cancel(RECRUITER, id, 0, "  ").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].field").value("reason"));
        cancel(RECRUITER, id, 0, "  Candidate asked to move it  ")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("cancelled"))
                .andExpect(jsonPath("$.cancellation.reason").value("Candidate asked to move it"))
                .andExpect(jsonPath("$.cancellation.by.id").value(RECRUITER.toString()))
                .andExpect(jsonPath("$.cancellation.at").value("2026-03-09T10:15:30.123456Z"))
                .andExpect(jsonPath("$.version").value(1));
        cancel(RECRUITER, id, 1, "again")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("interview_not_scheduled"));
        cancel(RECRUITER, id, 0, "stale")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("stale_version"));
        mvc.perform(get("/v1/organizations/{o}/interviews/mine", ORG).with(user(as(INTERVIEWER))))
                .andExpect(jsonPath("$.length()").value(0));
        cancel(RECRUITER, UUID.randomUUID(), 0, "x").andExpect(status().isNotFound());
    }

    @Test
    void concurrentCancelDetectedAtFlushIsAStaleVersion() throws Exception {
        schedule(RECRUITER, body("2026-03-17T09:00", "Europe/Madrid", 45, INTERVIEWER)).andExpect(status().isCreated());
        when(interviews.saveAndFlush(any(Interview.class)))
                .thenThrow(new ObjectOptimisticLockingFailureException(Interview.class, scheduled()));
        cancel(ADMIN, scheduled(), 0, "Clash")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("stale_version"));
    }

    @Test
    void anInterviewerWhoIsAlreadyBookedIsAConflictWithTheClashInTheRequestedZone() throws Exception {
        // 09:00–10:00 Madrid = 08:00–09:00 UTC.
        schedule(RECRUITER, body("2026-03-17T09:00", "Europe/Madrid", 60, INTERVIEWER)).andExpect(status().isCreated());
        UUID existing = scheduled();
        when(interviews.findOverlappingForApplicant(any(), any(), any(), any())).thenReturn(List.of());

        // 04:30 Bogota = 09:30 UTC: overlaps the last 30 minutes.
        schedule(RECRUITER, body("2026-03-17T03:30", "America/Bogota", 60, INTERVIEWER_2, INTERVIEWER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("scheduling_conflict"))
                .andExpect(jsonPath("$.conflicts.length()").value(1))
                .andExpect(jsonPath("$.conflicts[0].reason").value("interviewer_busy"))
                .andExpect(jsonPath("$.conflicts[0].person.id").value(INTERVIEWER.toString()))
                .andExpect(jsonPath("$.conflicts[0].interviewId").value(existing.toString()))
                .andExpect(jsonPath("$.conflicts[0].startsAt").value("2026-03-17T08:00:00Z"))
                .andExpect(jsonPath("$.conflicts[0].endsAt").value("2026-03-17T09:00:00Z"))
                .andExpect(jsonPath("$.conflicts[0].localStart").value("2026-03-17T03:00:00"))
                .andExpect(jsonPath("$.conflicts[0].localEnd").value("2026-03-17T04:00:00"))
                // Nothing about the other interview beyond its ID and times.
                .andExpect(jsonPath("$.conflicts[0].title").doesNotExist())
                .andExpect(jsonPath("$.conflicts[0].candidate").doesNotExist());
        assertThat(stored).hasSize(1);

        // Another interviewer at the same time is fine.
        schedule(RECRUITER, body("2026-03-17T09:00", "Europe/Madrid", 60, INTERVIEWER_2)).andExpect(status().isCreated());
    }

    @Test
    void theCandidateCannotBeInTwoInterviewsAtOnce() throws Exception {
        schedule(RECRUITER, body("2026-03-17T09:00", "Europe/Madrid", 60, INTERVIEWER)).andExpect(status().isCreated());
        UUID existing = scheduled();
        schedule(ADMIN, body("2026-03-17T09:15", "Europe/Madrid", 30, INTERVIEWER_2))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.conflicts.length()").value(1))
                .andExpect(jsonPath("$.conflicts[0].reason").value("candidate_busy"))
                .andExpect(jsonPath("$.conflicts[0].person").doesNotExist())
                .andExpect(jsonPath("$.conflicts[0].interviewId").value(existing.toString()));
        // Same interviewer and same candidate: both clashes, interviewer first.
        schedule(ADMIN, body("2026-03-17T08:30", "Europe/Madrid", 60, INTERVIEWER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.conflicts.length()").value(2))
                .andExpect(jsonPath("$.conflicts[0].reason").value("interviewer_busy"))
                .andExpect(jsonPath("$.conflicts[1].reason").value("candidate_busy"));
        assertThat(stored).hasSize(1);
    }

    @Test
    void backToBackInterviewsAndCancelledSlotsAreFree() throws Exception {
        schedule(RECRUITER, body("2026-03-17T09:00", "Europe/Madrid", 60, INTERVIEWER)).andExpect(status().isCreated());
        UUID first = scheduled();
        schedule(RECRUITER, body("2026-03-17T10:00", "Europe/Madrid", 60, INTERVIEWER)).andExpect(status().isCreated());
        schedule(RECRUITER, body("2026-03-17T08:00", "Europe/Madrid", 60, INTERVIEWER)).andExpect(status().isCreated());
        schedule(RECRUITER, body("2026-03-17T09:30", "Europe/Madrid", 15, INTERVIEWER_2))
                .andExpect(status().isConflict());
        cancel(RECRUITER, first, 0, "Moved").andExpect(status().isOk());
        schedule(RECRUITER, body("2026-03-17T09:30", "Europe/Madrid", 15, INTERVIEWER_2))
                .andExpect(status().isCreated());
        assertThat(stored).hasSize(4);
    }

    @Test
    void clashesAreFoundOnInstantsNotOnWallClockTimes() throws Exception {
        // 09:00 Madrid = 08:00 UTC; 09:00 Bogota = 14:00 UTC.
        schedule(RECRUITER, body("2026-03-17T09:00", "Europe/Madrid", 60, INTERVIEWER)).andExpect(status().isCreated());
        schedule(RECRUITER, body("2026-03-17T09:00", "America/Bogota", 60, INTERVIEWER))
                .andExpect(status().isCreated());
        // 03:00 Bogota = 08:00 UTC: a different wall clock, the same moment.
        schedule(RECRUITER, body("2026-03-17T03:00", "America/Bogota", 60, INTERVIEWER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.conflicts[0].reason").value("interviewer_busy"))
                .andExpect(jsonPath("$.conflicts[0].localStart").value("2026-03-17T03:00:00"));
        assertThat(stored).hasSize(2);
    }

    @Test
    void zonesThatChangeClocksOnDifferentDatesStillClashOnTheSameMoment() throws Exception {
        // 17 March: New York is already on summer time (UTC-4), Madrid not yet (UTC+1) — 5 hours apart, not 6.
        schedule(RECRUITER, body("2026-03-17T15:00", "Europe/Madrid", 60, INTERVIEWER)).andExpect(status().isCreated());
        UUID existing = scheduled();
        when(interviews.findOverlappingForApplicant(any(), any(), any(), any())).thenReturn(List.of());

        schedule(RECRUITER, body("2026-03-17T10:00", "America/New_York", 30, INTERVIEWER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.conflicts[0].interviewId").value(existing.toString()))
                .andExpect(jsonPath("$.conflicts[0].startsAt").value("2026-03-17T14:00:00Z"))
                .andExpect(jsonPath("$.conflicts[0].localStart").value("2026-03-17T10:00:00"))
                .andExpect(jsonPath("$.conflicts[0].localEnd").value("2026-03-17T11:00:00"));
        // A fixed six-hour difference would put this at 09:00–10:00 Madrid; it really ends as the other starts.
        schedule(RECRUITER, body("2026-03-17T09:00", "America/New_York", 60, INTERVIEWER))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.endsAt").value("2026-03-17T14:00:00Z"));
    }

    @Test
    void aClashAcrossTheAutumnClockChangeIsReportedWithItsRealLength() throws Exception {
        // 01:30 Madrid summer time (UTC+2) on 25 October, two real hours: ends 02:30 winter time (UTC+1).
        schedule(RECRUITER, body("2026-10-25T01:30", "Europe/Madrid", 120, INTERVIEWER))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.startsAt").value("2026-10-24T23:30:00Z"))
                .andExpect(jsonPath("$.endsAt").value("2026-10-25T01:30:00Z"))
                .andExpect(jsonPath("$.localStart").value("2026-10-25T01:30:00"))
                .andExpect(jsonPath("$.localEnd").value("2026-10-25T02:30:00"))
                .andExpect(jsonPath("$.durationMinutes").value(120));
        when(interviews.findOverlappingForApplicant(any(), any(), any(), any())).thenReturn(List.of());

        // 03:00 Madrid winter time = 02:00 UTC: after the existing one, whatever the wall clocks say.
        schedule(RECRUITER, body("2026-10-25T03:00", "Europe/Madrid", 30, INTERVIEWER))
                .andExpect(status().isCreated());
        // 01:00 UTC is inside it; the clash is shown on the UTC clock the request used.
        schedule(RECRUITER, body("2026-10-25T01:00", "UTC", 15, INTERVIEWER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.conflicts.length()").value(1))
                .andExpect(jsonPath("$.conflicts[0].localStart").value("2026-10-24T23:30:00"))
                .andExpect(jsonPath("$.conflicts[0].localEnd").value("2026-10-25T01:30:00"));
        // 01:30 UTC starts exactly when it ends.
        schedule(RECRUITER, body("2026-10-25T01:30", "UTC", 15, INTERVIEWER)).andExpect(status().isCreated());
        assertThat(stored).hasSize(3);
    }

    @Test
    void clashesInZonesWithHalfAndQuarterHourOffsetsAreShownOnThatClock() throws Exception {
        // 14:30 Kolkata (UTC+05:30) = 09:00 UTC.
        schedule(RECRUITER, body("2026-03-17T14:30", "Asia/Kolkata", 60, INTERVIEWER)).andExpect(status().isCreated());
        when(interviews.findOverlappingForApplicant(any(), any(), any(), any())).thenReturn(List.of());

        // 15:44 Kathmandu (UTC+05:45) = 09:59 UTC: one minute of overlap is a clash.
        schedule(RECRUITER, body("2026-03-17T15:44", "Asia/Kathmandu", 15, INTERVIEWER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.conflicts[0].localStart").value("2026-03-17T14:45:00"))
                .andExpect(jsonPath("$.conflicts[0].localEnd").value("2026-03-17T15:45:00"));
        // 15:45 Kathmandu = 10:00 UTC: free.
        schedule(RECRUITER, body("2026-03-17T15:45", "Asia/Kathmandu", 15, INTERVIEWER))
                .andExpect(status().isCreated());
        // 09:59 Madrid (UTC+1) ends 10:14, i.e. 09:14 UTC: overlaps the first interview by 14 minutes.
        schedule(RECRUITER, body("2026-03-17T09:59", "Europe/Madrid", 15, INTERVIEWER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.conflicts[0].localStart").value("2026-03-17T10:00:00"));
    }

    @Test
    void everyClashOfEveryInterviewerIsListedInNameThenTimeOrder() throws Exception {
        schedule(RECRUITER, body("2026-03-17T10:00", "Europe/Madrid", 30, INTERVIEWER_2))
                .andExpect(status().isCreated());
        UUID later = scheduled();
        when(interviews.findOverlappingForApplicant(any(), any(), any(), any())).thenReturn(List.of());
        schedule(RECRUITER, body("2026-03-17T09:00", "Europe/Madrid", 30, INTERVIEWER_2, INTERVIEWER))
                .andExpect(status().isCreated());
        UUID earlier = stored.keySet().stream().filter(id -> !id.equals(later)).findFirst().orElseThrow();

        // Test display names are "Name " + the UUID's last two digits: "Name 05" sorts before "Name 06".
        schedule(ADMIN, body("2026-03-17T08:45", "Europe/Madrid", 120, INTERVIEWER_2, INTERVIEWER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.conflicts.length()").value(3))
                .andExpect(jsonPath("$.conflicts[0].person.id").value(INTERVIEWER.toString()))
                .andExpect(jsonPath("$.conflicts[0].interviewId").value(earlier.toString()))
                .andExpect(jsonPath("$.conflicts[1].person.id").value(INTERVIEWER_2.toString()))
                .andExpect(jsonPath("$.conflicts[1].interviewId").value(earlier.toString()))
                .andExpect(jsonPath("$.conflicts[2].person.id").value(INTERVIEWER_2.toString()))
                .andExpect(jsonPath("$.conflicts[2].interviewId").value(later.toString()));
        assertThat(stored).hasSize(2);
    }

    @Test
    void locksAreTakenBeforeLookingForConflictsAndOnlyForValidRequests() throws Exception {
        schedule(RECRUITER, body("2026-03-17T09:00", "Europe/Madrid", 60, INTERVIEWER_2, INTERVIEWER))
                .andExpect(status().isCreated());
        var order = org.mockito.Mockito.inOrder(locks, interviews);
        order.verify(locks).lock(eq(ORG), eq(java.util.Set.of(INTERVIEWER, INTERVIEWER_2)), eq(APPLICANT));
        order.verify(interviews).findOverlappingForInterviewers(eq(ORG), anyCollection(), any(), any());
        order.verify(interviews).save(any(Interview.class));

        org.mockito.Mockito.clearInvocations(locks);
        schedule(RECRUITER, body("2026-03-29T02:30", "Europe/Madrid", 60, INTERVIEWER))
                .andExpect(status().isUnprocessableEntity());
        schedule(MANAGER, body("2026-03-18T09:00", "Europe/Madrid", 60, INTERVIEWER))
                .andExpect(status().isForbidden());
        verify(locks, never()).lock(any(), any(), any());
    }
}
