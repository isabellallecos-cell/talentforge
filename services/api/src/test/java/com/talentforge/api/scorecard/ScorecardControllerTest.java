package com.talentforge.api.scorecard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.talentforge.api.access.OrganizationAccess;
import com.talentforge.api.application.ApplicationRepository;
import com.talentforge.api.identity.AppUserDetails;
import com.talentforge.api.identity.MembershipRepository;
import com.talentforge.api.identity.Role;
import com.talentforge.api.identity.UserAccount;
import com.talentforge.api.identity.UserAccountRepository;
import com.talentforge.api.interview.Interview;
import com.talentforge.api.interview.InterviewFormat;
import com.talentforge.api.interview.InterviewRepository;
import com.talentforge.api.security.SecurityConfig;
import com.talentforge.api.web.ApiExceptionHandler;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * HTTP contract of scorecards through the real {@link ScorecardService} and
 * {@link OrganizationAccess}; repositories are in-memory fakes.
 */
@WebMvcTest(ScorecardController.class)
@Import({SecurityConfig.class, ApiExceptionHandler.class, OrganizationAccess.class, ScorecardService.class,
        ScorecardControllerTest.FixedClock.class})
class ScorecardControllerTest {

    private static final UUID ORG = UUID.fromString("00000000-0000-4000-8000-0000000000aa");
    private static final UUID RECRUITER = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID MANAGER = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID INTERVIEWER = UUID.fromString("00000000-0000-4000-8000-000000000005");
    private static final UUID INTERVIEWER_2 = UUID.fromString("00000000-0000-4000-8000-000000000006");
    private static final UUID OUTSIDER = UUID.fromString("00000000-0000-4000-8000-000000000007");
    private static final UUID ADMIN = UUID.fromString("00000000-0000-4000-8000-000000000009");
    private static final UUID STRANGER = UUID.fromString("00000000-0000-4000-8000-000000000077");
    private static final UUID APPLICATION = UUID.fromString("00000000-0000-4000-8000-00000000a001");
    private static final Instant NOW = Instant.parse("2026-03-09T10:15:30.123456789Z");
    private static final OffsetDateTime NOW_AT = OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC);

    private static final String COMPLETE = """
            {"version": %s, "recommendation": "yes", "summary": "Clear reasoning on the synthetic case.",
             "ratings": [
               {"criterion": "role_skills", "rating": 3, "notes": "Solid on the exercise."},
               {"criterion": "problem_solving", "rating": 4},
               {"criterion": "communication", "rating": 3},
               {"criterion": "collaboration", "rating": 2, "notes": "  "}]}
            """;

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
    private InterviewRepository interviews;

    @MockitoBean
    private ScorecardRepository scorecards;

    private final Map<UUID, Interview> storedInterviews = new LinkedHashMap<>();
    private final Map<UUID, Scorecard> stored = new LinkedHashMap<>();
    private Interview past;
    private Interview future;

    @BeforeEach
    void setUp() {
        Map<UUID, Role> roles = Map.of(RECRUITER, Role.RECRUITER, MANAGER, Role.HIRING_MANAGER,
                INTERVIEWER, Role.INTERVIEWER, INTERVIEWER_2, Role.INTERVIEWER, OUTSIDER, Role.INTERVIEWER,
                ADMIN, Role.ADMIN);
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
        when(applications.existsByOrganizationIdAndId(ORG, APPLICATION)).thenReturn(true);

        past = interview(NOW_AT.minusHours(2), INTERVIEWER, INTERVIEWER_2, MANAGER);
        future = interview(NOW_AT.plusDays(2), INTERVIEWER);
        when(interviews.findByOrganizationIdAndId(any(), any())).thenAnswer(call -> ORG.equals(call.getArgument(0))
                ? Optional.ofNullable(storedInterviews.get(call.<UUID>getArgument(1)))
                : Optional.empty());
        when(interviews.findByOrganizationIdAndApplicationIdOrderByStartsAtAscIdAsc(ORG, APPLICATION))
                .thenAnswer(call -> List.copyOf(storedInterviews.values()));

        when(scorecards.findByOrganizationIdAndInterviewIdAndAuthorId(any(), any(), any())).thenAnswer(call ->
                stored.values().stream()
                        .filter(c -> c.getOrganizationId().equals(call.getArgument(0))
                                && c.getInterviewId().equals(call.getArgument(1))
                                && c.getAuthorId().equals(call.getArgument(2)))
                        .findFirst());
        when(scorecards.findByOrganizationIdAndInterviewIdIn(eq(ORG), anyCollection())).thenAnswer(call -> {
            Collection<UUID> ids = call.getArgument(1);
            return stored.values().stream().filter(c -> ids.contains(c.getInterviewId())).toList();
        });
        // Mimics JPA: a new row gets version 0, every update bumps it.
        when(scorecards.saveAndFlush(any(Scorecard.class))).thenAnswer(call -> {
            Scorecard card = call.getArgument(0);
            Long version = card.getVersion();
            ReflectionTestUtils.setField(card, "version", version == null ? 0L : version + 1);
            stored.put(card.getId(), card);
            return card;
        });
    }

    private Interview interview(OffsetDateTime startsAt, UUID... interviewers) {
        Interview interview = new Interview(ORG, APPLICATION, "Technical interview", InterviewFormat.VIDEO, null,
                startsAt, startsAt.plusHours(1), "Europe/Madrid", List.of(interviewers), RECRUITER,
                NOW_AT.minusDays(7));
        ReflectionTestUtils.setField(interview, "version", 0L);
        storedInterviews.put(interview.getId(), interview);
        return interview;
    }

    private static AppUserDetails as(UUID id) {
        return new AppUserDetails(id, "someone@example.org", "Someone", null, true);
    }

    private ResultActions mine(UUID actor, Interview interview) throws Exception {
        return mvc.perform(get("/v1/organizations/{o}/interviews/{i}/scorecards/mine", ORG, interview.getId())
                .with(user(as(actor))));
    }

    private ResultActions save(UUID actor, Interview interview, String json) throws Exception {
        return mvc.perform(put("/v1/organizations/{o}/interviews/{i}/scorecards/mine", ORG, interview.getId())
                .with(csrf()).with(user(as(actor)))
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions submit(UUID actor, Interview interview, long version) throws Exception {
        return mvc.perform(post("/v1/organizations/{o}/interviews/{i}/scorecards/mine/submit", ORG,
                interview.getId())
                .with(csrf()).with(user(as(actor)))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\": %d}".formatted(version)));
    }

    private ResultActions forApplication(UUID actor) throws Exception {
        return mvc.perform(get("/v1/organizations/{o}/applications/{a}/scorecards", ORG, APPLICATION)
                .with(user(as(actor))));
    }

    private void submitComplete(UUID actor, Interview interview, String recommendation) throws Exception {
        save(actor, interview, COMPLETE.formatted("null").replace("\"yes\"", "\"" + recommendation + "\""))
                .andExpect(status().isOk());
        submit(actor, interview, 0).andExpect(status().isOk());
    }

    @Test
    void templateListsCriteriaScaleAndRecommendations() throws Exception {
        mvc.perform(get("/v1/scorecard-template").with(user(as(INTERVIEWER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.criteria[*].key")
                        .value(org.hamcrest.Matchers.contains("role_skills", "problem_solving", "communication",
                                "collaboration")))
                .andExpect(jsonPath("$.ratingScale[*].value").value(org.hamcrest.Matchers.contains("1", "2", "3", "4")))
                .andExpect(jsonPath("$.recommendations[*].value")
                        .value(org.hamcrest.Matchers.contains("strong_no", "no", "yes", "strong_yes")));
        mvc.perform(get("/v1/scorecard-template")).andExpect(status().isUnauthorized());
    }

    @Test
    void anInterviewerWithoutAScorecardSeesWhatIsMissing() throws Exception {
        mine(INTERVIEWER, past)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("not_started"))
                .andExpect(jsonPath("$.id").doesNotExist())
                .andExpect(jsonPath("$.version").doesNotExist())
                .andExpect(jsonPath("$.applicationId").value(APPLICATION.toString()))
                .andExpect(jsonPath("$.missing").value(org.hamcrest.Matchers.contains("ratings.role_skills",
                        "ratings.problem_solving", "ratings.communication", "ratings.collaboration",
                        "recommendation", "summary")));
    }

    @Test
    void draftThenSubmitMakesTheScorecardFinal() throws Exception {
        save(INTERVIEWER, past, """
                {"version": null, "summary": "  ", "ratings": [{"criterion": "communication", "rating": 3}]}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("draft"))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.summary").doesNotExist())
                .andExpect(jsonPath("$.ratings[0].label").value("Communication"))
                .andExpect(jsonPath("$.missing").value(org.hamcrest.Matchers.contains("ratings.role_skills",
                        "ratings.problem_solving", "ratings.collaboration", "recommendation", "summary")));

        submit(INTERVIEWER, past, 0)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[*].field").value(org.hamcrest.Matchers.contains(
                        "ratings.role_skills", "ratings.problem_solving", "ratings.collaboration",
                        "recommendation", "summary")));

        save(INTERVIEWER, past, COMPLETE.formatted("0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.missing").isEmpty())
                // Ratings come back in criterion order whatever order they were sent in; blank notes become null.
                .andExpect(jsonPath("$.ratings[*].criterion").value(org.hamcrest.Matchers.contains(
                        "role_skills", "problem_solving", "communication", "collaboration")))
                .andExpect(jsonPath("$.ratings[3].notes").doesNotExist());

        submit(INTERVIEWER, past, 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("submitted"))
                .andExpect(jsonPath("$.submittedAt").value("2026-03-09T10:15:30.123456Z"))
                .andExpect(jsonPath("$.version").value(2));

        save(INTERVIEWER, past, COMPLETE.formatted("2"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("scorecard_submitted"));
        submit(INTERVIEWER, past, 2)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("scorecard_submitted"));
    }

    @Test
    void staleTabsAndRacingFirstDraftsGetAConflict() throws Exception {
        save(INTERVIEWER, past, COMPLETE.formatted("null")).andExpect(status().isOk());
        // A second tab that also thinks there is no scorecard yet.
        save(INTERVIEWER, past, COMPLETE.formatted("null"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("stale_version"));
        save(INTERVIEWER, past, COMPLETE.formatted("7"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("stale_version"));
        submit(INTERVIEWER, past, 5)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("stale_version"));

        // Two first drafts committed at the same time: the unique (interview, author) key refuses the second.
        when(scorecards.saveAndFlush(any(Scorecard.class)))
                .thenThrow(new DataIntegrityViolationException("scorecards_author_key"));
        save(INTERVIEWER_2, past, COMPLETE.formatted("null"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("stale_version"));
    }

    @Test
    void submittingBeforeTheInterviewStartsOrWithoutADraftIsRefused() throws Exception {
        submit(INTERVIEWER, future, 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("scorecard_not_started"));
        save(INTERVIEWER, future, COMPLETE.formatted("null")).andExpect(status().isOk());
        submit(INTERVIEWER, future, 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("interview_not_started"));
    }

    @Test
    void aCancelledInterviewTakesNoFeedback() throws Exception {
        save(INTERVIEWER, past, COMPLETE.formatted("null")).andExpect(status().isOk());
        past.cancel(RECRUITER, "Candidate withdrew", NOW_AT);
        save(INTERVIEWER, past, COMPLETE.formatted("0"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("interview_cancelled"));
        submit(INTERVIEWER, past, 0)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("interview_cancelled"));
    }

    @Test
    void invalidRatingsAreListedByField() throws Exception {
        save(INTERVIEWER, past, """
                {"version": null, "recommendation": "maybe",
                 "ratings": [{"criterion": "charisma", "rating": 3},
                             {"criterion": "communication", "rating": 5},
                             {"criterion": "collaboration", "rating": 2},
                             {"criterion": "collaboration", "rating": 3}]}
                """)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[*].field").value(org.hamcrest.Matchers.contains(
                        "ratings[0].criterion", "ratings[1].rating", "ratings[3].criterion", "recommendation")));
        save(INTERVIEWER, past, "{\"version\": null}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].field").value("ratings"));
        save(INTERVIEWER, past, "{\"version\": null, \"summary\": \"%s\", \"ratings\": []}"
                .formatted("x".repeat(4001)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].field").value("summary"));
        assertThat(stored).isEmpty();
    }

    @Test
    void onlyAssignedInterviewersWithThePermissionWriteScorecards() throws Exception {
        // Recruiters schedule interviews but do not give feedback.
        mine(RECRUITER, past).andExpect(status().isForbidden());
        save(RECRUITER, past, COMPLETE.formatted("null")).andExpect(status().isForbidden());
        // Interviewers not assigned to this interview, and admins not on the panel, see "not found".
        mine(OUTSIDER, past).andExpect(status().isNotFound());
        save(OUTSIDER, past, COMPLETE.formatted("null")).andExpect(status().isNotFound());
        save(ADMIN, past, COMPLETE.formatted("null")).andExpect(status().isNotFound());
        // Not a member of the organization.
        mine(STRANGER, past).andExpect(status().isNotFound());
        // A hiring manager on the panel writes their own.
        save(MANAGER, past, COMPLETE.formatted("null")).andExpect(status().isOk());
        assertThat(stored.values()).extracting(Scorecard::getAuthorId).containsExactly(MANAGER);
    }

    @Test
    void draftsArePrivateAndStaffSeeSubmittedScorecards() throws Exception {
        submitComplete(INTERVIEWER, past, "strong_yes");
        save(INTERVIEWER_2, past, COMPLETE.formatted("null")).andExpect(status().isOk());

        forApplication(RECRUITER)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scorecards.length()").value(1))
                .andExpect(jsonPath("$.scorecards[0].author.id").value(INTERVIEWER.toString()))
                .andExpect(jsonPath("$.scorecards[0].recommendation").value("strong_yes"))
                .andExpect(jsonPath("$.recommendations.strong_yes").value(1))
                .andExpect(jsonPath("$.recommendations.no").value(0))
                .andExpect(jsonPath("$.withheld").value(0))
                .andExpect(jsonPath("$.interviews[0].interviewId").value(past.getId().toString()))
                .andExpect(jsonPath("$.interviews[0].expected").value(3))
                .andExpect(jsonPath("$.interviews[0].submitted").value(1))
                .andExpect(jsonPath("$.interviews[1].expected").value(1))
                .andExpect(jsonPath("$.interviews[1].submitted").value(0));

        // Interviewers never browse an application's feedback.
        forApplication(INTERVIEWER).andExpect(status().isForbidden());
        forApplication(STRANGER).andExpect(status().isNotFound());
        mvc.perform(get("/v1/organizations/{o}/applications/{a}/scorecards", ORG, UUID.randomUUID())
                .with(user(as(RECRUITER)))).andExpect(status().isNotFound());
    }

    @Test
    void aPanelMemberSeesColleaguesFeedbackOnlyAfterSubmittingTheirOwn() throws Exception {
        submitComplete(INTERVIEWER, past, "no");
        submitComplete(INTERVIEWER_2, past, "yes");

        forApplication(MANAGER)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scorecards").isEmpty())
                .andExpect(jsonPath("$.withheld").value(2))
                .andExpect(jsonPath("$.recommendations.yes").value(0))
                .andExpect(jsonPath("$.interviews[0].withheldFromMe").value(true))
                .andExpect(jsonPath("$.interviews[0].submitted").value(2));

        submitComplete(MANAGER, past, "strong_no");
        forApplication(MANAGER)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scorecards.length()").value(3))
                .andExpect(jsonPath("$.withheld").value(0))
                .andExpect(jsonPath("$.interviews[0].withheldFromMe").value(false))
                .andExpect(jsonPath("$.recommendations.strong_no").value(1))
                .andExpect(jsonPath("$.recommendations.no").value(1))
                .andExpect(jsonPath("$.recommendations.yes").value(1));
    }
}
