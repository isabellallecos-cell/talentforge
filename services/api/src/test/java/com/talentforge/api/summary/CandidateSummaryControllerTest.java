package com.talentforge.api.summary;

import static com.talentforge.api.summary.SummaryFixtures.interview;
import static com.talentforge.api.summary.SummaryFixtures.rating;
import static com.talentforge.api.summary.SummaryFixtures.submitted;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.talentforge.api.access.OrganizationAccess;
import com.talentforge.api.application.ApplicationRepository;
import com.talentforge.api.identity.AppUserDetails;
import com.talentforge.api.identity.MembershipRepository;
import com.talentforge.api.identity.Role;
import com.talentforge.api.identity.UserAccount;
import com.talentforge.api.identity.UserAccountRepository;
import com.talentforge.api.interview.Interview;
import com.talentforge.api.interview.InterviewRepository;
import com.talentforge.api.scorecard.Recommendation;
import com.talentforge.api.scorecard.Scorecard;
import com.talentforge.api.scorecard.ScorecardCriterion;
import com.talentforge.api.scorecard.ScorecardRepository;
import com.talentforge.api.security.SecurityConfig;
import com.talentforge.api.web.ApiExceptionHandler;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * HTTP contract of candidate summary drafts through the real service, evidence
 * reader, prompt, parser and mock model; repositories are in-memory fakes.
 */
@WebMvcTest(CandidateSummaryController.class)
@Import({SecurityConfig.class, ApiExceptionHandler.class, OrganizationAccess.class, CandidateSummaryService.class,
        SummaryEvidenceReader.class, SummaryPrompts.class, SummaryOutputParser.class,
        CandidateSummaryControllerTest.Beans.class})
class CandidateSummaryControllerTest {

    private static final UUID ORG = UUID.fromString("00000000-0000-4000-8000-0000000000aa");
    private static final UUID RECRUITER = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID MANAGER = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID ADMIN = UUID.fromString("00000000-0000-4000-8000-000000000003");
    private static final UUID INTERVIEWER = UUID.fromString("00000000-0000-4000-8000-000000000005");
    private static final UUID INTERVIEWER_2 = UUID.fromString("00000000-0000-4000-8000-000000000006");
    private static final UUID STRANGER = UUID.fromString("00000000-0000-4000-8000-000000000077");
    private static final UUID APPLICATION = UUID.fromString("00000000-0000-4000-8000-00000000a001");
    private static final Instant NOW = Instant.parse("2026-03-09T10:15:30.123456789Z");
    private static final OffsetDateTime NOW_AT = OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC);

    /** Delegates to the mock model unless a test swaps in another behaviour. */
    static class SwitchableModel implements SummaryModel {
        private final MockSummaryModel mock = new MockSummaryModel();
        Function<SummaryPrompt, Reply> behaviour = mock::draft;
        final List<SummaryPrompt> prompts = new ArrayList<>();

        @Override
        public String name() {
            return mock.name();
        }

        @Override
        public String version() {
            return mock.version();
        }

        @Override
        public Reply draft(SummaryPrompt prompt) {
            prompts.add(prompt);
            return behaviour.apply(prompt);
        }
    }

    @TestConfiguration
    static class Beans {
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }

        @Bean
        SwitchableModel summaryModel() {
            return new SwitchableModel();
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private SwitchableModel model;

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

    @MockitoBean
    private CandidateSummaryRepository summaries;

    private final Map<UUID, Interview> storedInterviews = new LinkedHashMap<>();
    private final Map<UUID, Scorecard> storedCards = new LinkedHashMap<>();
    private final Map<UUID, CandidateSummary> stored = new LinkedHashMap<>();
    private long tokensUsedToday;
    private Interview past;

    @BeforeEach
    void setUp() {
        model.behaviour = new MockSummaryModel()::draft;
        model.prompts.clear();
        Map<UUID, Role> roles = Map.of(RECRUITER, Role.RECRUITER, MANAGER, Role.HIRING_MANAGER, ADMIN, Role.ADMIN,
                INTERVIEWER, Role.INTERVIEWER, INTERVIEWER_2, Role.INTERVIEWER);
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
        when(interviews.findByOrganizationIdAndApplicationIdOrderByStartsAtAscIdAsc(ORG, APPLICATION))
                .thenAnswer(call -> storedInterviews.values().stream()
                        .sorted(Comparator.comparing(Interview::getStartsAt)).toList());
        when(scorecards.findByOrganizationIdAndInterviewIdIn(eq(ORG), anyCollection())).thenAnswer(call -> {
            Collection<UUID> ids = call.getArgument(1);
            return storedCards.values().stream().filter(c -> ids.contains(c.getInterviewId())).toList();
        });

        when(summaries.findByOrganizationIdAndApplicationIdAndEvidenceSha256AndModelNameAndModelVersionAndPromptVersion(
                any(), any(), any(), any(), any(), any())).thenAnswer(call -> stored.values().stream()
                        .filter(s -> s.getOrganizationId().equals(call.getArgument(0))
                                && s.getApplicationId().equals(call.getArgument(1))
                                && s.getEvidenceSha256().equals(call.getArgument(2))
                                && s.getModelName().equals(call.getArgument(3))
                                && s.getModelVersion().equals(call.getArgument(4))
                                && s.getPromptVersion().equals(call.getArgument(5)))
                        .findFirst());
        when(summaries.findByOrganizationIdAndApplicationIdAndId(any(), any(), any())).thenAnswer(call ->
                Optional.ofNullable(stored.get(call.<UUID>getArgument(2)))
                        .filter(s -> s.getOrganizationId().equals(call.getArgument(0))
                                && s.getApplicationId().equals(call.getArgument(1))));
        when(summaries.findForReview(any(), any(), any())).thenAnswer(call ->
                Optional.ofNullable(stored.get(call.<UUID>getArgument(2)))
                        .filter(s -> s.getOrganizationId().equals(call.getArgument(0))
                                && s.getApplicationId().equals(call.getArgument(1))));
        when(summaries.findByOrganizationIdAndApplicationIdOrderByCreatedAtDescIdDesc(any(), any(), any(Limit.class)))
                .thenAnswer(call -> stored.values().stream()
                        .filter(s -> s.getOrganizationId().equals(call.getArgument(0))
                                && s.getApplicationId().equals(call.getArgument(1)))
                        .toList().reversed());
        when(summaries.tokensUsedSince(eq(ORG), any())).thenAnswer(call -> {
            assertThat(call.<OffsetDateTime>getArgument(1)).isEqualTo(OffsetDateTime.parse("2026-03-09T00:00Z"));
            return tokensUsedToday;
        });
        when(summaries.saveAndFlush(any(CandidateSummary.class))).thenAnswer(call -> {
            CandidateSummary summary = call.getArgument(0);
            stored.put(summary.getId(), summary);
            return summary;
        });

        past = interview(ORG, APPLICATION, NOW_AT.minusDays(1), INTERVIEWER, INTERVIEWER_2);
        storedInterviews.put(past.getId(), past);
    }

    private void submit(Interview interview, UUID author, String summary) {
        Scorecard card = submitted(interview, author, interview.getEndsAt().plusMinutes(storedCards.size() + 1),
                summary, rating(ScorecardCriterion.ROLE_SKILLS, 3, "Solid on the exercise."),
                rating(ScorecardCriterion.COMMUNICATION, 4, null));
        storedCards.put(card.getId(), card);
    }

    private static AppUserDetails as(UUID id) {
        return new AppUserDetails(id, "someone@example.org", "Someone", null, true);
    }

    private ResultActions generate(UUID actor) throws Exception {
        return mvc.perform(post("/v1/organizations/{o}/applications/{a}/summaries", ORG, APPLICATION)
                .with(csrf()).with(user(as(actor))));
    }

    private ResultActions list(UUID actor) throws Exception {
        return mvc.perform(get("/v1/organizations/{o}/applications/{a}/summaries", ORG, APPLICATION)
                .with(user(as(actor))));
    }

    private ResultActions detail(UUID actor, Object id) throws Exception {
        return mvc.perform(get("/v1/organizations/{o}/applications/{a}/summaries/{s}", ORG, APPLICATION, id)
                .with(user(as(actor))));
    }

    private ResultActions review(UUID actor, Object id, String json) throws Exception {
        return mvc.perform(post("/v1/organizations/{o}/applications/{a}/summaries/{s}/review", ORG, APPLICATION, id)
                .with(csrf()).with(user(as(actor)))
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(json));
    }

    private String draft(UUID actor) throws Exception {
        return JsonPath.read(generate(actor).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
    }

    @Test
    void recruiterGetsACitedDraftAndTheSameEvidenceGivesTheSameDraft() throws Exception {
        submit(past, INTERVIEWER, "Explained the trade-offs well. Asked good questions.");
        submit(past, INTERVIEWER_2, "Needed hints on the second task.");

        String body = generate(RECRUITER)
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.status").value("draft"))
                .andExpect(jsonPath("$.review").isEmpty())
                .andExpect(jsonPath("$.approvedPoints").isEmpty())
                .andExpect(jsonPath("$.applicationId").value(APPLICATION.toString()))
                .andExpect(jsonPath("$.requestedBy.id").value(RECRUITER.toString()))
                .andExpect(jsonPath("$.model.name").value("mock-summarizer"))
                .andExpect(jsonPath("$.model.version").value("1"))
                .andExpect(jsonPath("$.promptVersion").value("candidate-summary.v1"))
                .andExpect(jsonPath("$.evidence[*].id").value(contains("E1", "E2", "E3", "E4", "E5", "E6")))
                .andExpect(jsonPath("$.evidence[0].kind").value("scorecard_summary"))
                .andExpect(jsonPath("$.evidence[1].text").value("Role skills: rated 3 of 4 (Meets). Notes: Solid on the exercise."))
                .andExpect(jsonPath("$.points[0].text").value("Role skills: rated 3 and 3 of 4 across 2 scorecards."))
                .andExpect(jsonPath("$.points[0].citations").value(contains("E2", "E5")))
                .andExpect(jsonPath("$.points[2].citations").value(contains("E1")))
                .andExpect(jsonPath("$.tokens.input").isNumber())
                .andExpect(jsonPath("$.notice").value(org.hamcrest.Matchers.startsWith("AI-generated draft")))
                // Recommendations are never part of the evidence or the summary.
                .andExpect(jsonPath("$.evidence[?(@.kind == 'recommendation')]").isEmpty())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");

        generate(RECRUITER)
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(id));
        assertThat(stored).hasSize(1);
        assertThat(model.prompts).hasSize(1);

        detail(MANAGER, id).andExpect(status().isOk()).andExpect(jsonPath("$.points", hasSize(4)));
        list(MANAGER).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(id)))
                .andExpect(jsonPath("$.withheld").value(0));
    }

    @Test
    void newFeedbackGivesANewDraftAndTheListIsNewestFirst() throws Exception {
        submit(past, INTERVIEWER, "First feedback.");
        String first = JsonPath.read(generate(RECRUITER).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        submit(past, INTERVIEWER_2, "Second feedback.");
        String second = JsonPath.read(generate(RECRUITER).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        list(RECRUITER).andExpect(jsonPath("$.items[*].id").value(contains(second, first)));
    }

    @Test
    void nothingToSummarizeWithoutSubmittedFeedback() throws Exception {
        generate(RECRUITER).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("no_evidence"));
        Scorecard draft = new Scorecard(ORG, past.getId(), INTERVIEWER, NOW_AT.minusHours(3));
        draft.edit(Recommendation.YES, "Draft only.", List.of(), NOW_AT.minusHours(3));
        storedCards.put(draft.getId(), draft);
        generate(RECRUITER).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("no_evidence"));
        assertThat(model.prompts).isEmpty();
    }

    @Test
    void onlyCandidateManagersGenerateAndCandidateViewersRead() throws Exception {
        submit(past, INTERVIEWER, "Feedback.");
        generate(MANAGER).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("forbidden"));
        generate(INTERVIEWER).andExpect(status().isForbidden());
        list(INTERVIEWER).andExpect(status().isForbidden());
        generate(STRANGER).andExpect(status().isNotFound());
        list(STRANGER).andExpect(status().isNotFound());
        mvc.perform(post("/v1/organizations/{o}/applications/{a}/summaries", ORG, APPLICATION).with(csrf()))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/v1/organizations/{o}/applications/{a}/summaries", ORG, APPLICATION)
                .with(user(as(RECRUITER)))).andExpect(status().isForbidden());
        mvc.perform(post("/v1/organizations/{o}/applications/{a}/summaries", ORG, UUID.randomUUID())
                .with(csrf()).with(user(as(RECRUITER)))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Application not found."));
        detail(RECRUITER, UUID.randomUUID()).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Summary not found."));
        detail(RECRUITER, "not-a-uuid").andExpect(status().isBadRequest());
        assertThat(model.prompts).isEmpty();
    }

    @Test
    void draftsQuotingFeedbackTheCallerStillOwesStayHidden() throws Exception {
        Interview upcoming = interview(ORG, APPLICATION, NOW_AT.plusHours(1), MANAGER, INTERVIEWER);
        storedInterviews.put(upcoming.getId(), upcoming);
        submit(upcoming, INTERVIEWER, "Early feedback on the panel.");
        String id = JsonPath.read(generate(RECRUITER).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");

        list(MANAGER).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.withheld").value(1));
        detail(MANAGER, id).andExpect(status().isNotFound());

        submit(upcoming, MANAGER, "My own feedback.");
        detail(MANAGER, id).andExpect(status().isOk());
        list(MANAGER).andExpect(jsonPath("$.withheld").value(0)).andExpect(jsonPath("$.items", hasSize(1)));
    }

    @Test
    void modelOutagesAndFailuresSaveNothing() throws Exception {
        submit(past, INTERVIEWER, "Feedback.");
        model.behaviour = prompt -> new DisabledSummaryModel().draft(prompt);
        generate(RECRUITER).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("model_unavailable"));

        model.behaviour = prompt -> {
            throw new IllegalStateException("provider echoed: " + prompt.userMessage());
        };
        generate(RECRUITER).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("model_unavailable"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("Feedback"))));
        assertThat(stored).isEmpty();
    }

    @Test
    void uncitedOrMalformedModelOutputIsRefused() throws Exception {
        submit(past, INTERVIEWER, "Feedback.");
        for (String reply : List.of("Here is a summary: strong candidate, hire.",
                "{\"points\": [{\"text\": \"Strong.\", \"citations\": [\"E42\"]}]}",
                "{\"points\": [{\"text\": \"Strong.\", \"citations\": [\"" + past.getId() + "\"]}]}",
                "{\"points\": [{\"text\": \"Strong.\", \"citations\": [\"E1\"]}], \"stage\": \"offer\"}",
                "{\"points\": [{\"text\": \"Strong.\"}]}")) {
            model.behaviour = prompt -> new SummaryModel.Reply(reply, 10, 10);
            generate(RECRUITER).andExpect(status().isBadGateway())
                    .andExpect(jsonPath("$.code").value("model_output_invalid"));
        }
        assertThat(stored).isEmpty();
    }

    @Test
    void theDailyTokenBudgetStopsNewDraftsButNotReplays() throws Exception {
        submit(past, INTERVIEWER, "Feedback.");
        generate(RECRUITER).andExpect(status().isCreated());
        tokensUsedToday = 200_000;
        generate(RECRUITER).andExpect(status().isOk());
        submit(past, INTERVIEWER_2, "More feedback.");
        generate(RECRUITER).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("budget_exceeded"));
        assertThat(model.prompts).hasSize(1);
    }

    @Test
    void aConcurrentDuplicateReturnsTheStoredDraft() throws Exception {
        submit(past, INTERVIEWER, "Feedback.");
        String id = JsonPath.read(generate(RECRUITER).andReturn().getResponse().getContentAsString(), "$.id");
        // Simulate the other request winning: the lookup misses once, then the insert hits the unique key.
        CandidateSummary winner = stored.get(UUID.fromString(id));
        stored.clear();
        when(summaries.saveAndFlush(any(CandidateSummary.class))).thenAnswer(call -> {
            stored.put(winner.getId(), winner);
            throw new DataIntegrityViolationException("candidate_summaries_evidence_key");
        });
        generate(RECRUITER).andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(id));
        assertThat(stored).containsOnlyKeys(winner.getId());
    }

    @Test
    void theModelNeverSeesContactDetailsOrRecommendations() throws Exception {
        submit(past, INTERVIEWER, "Reach the candidate at cand.idate@example.org or +34 612 345 678.");
        generate(RECRUITER).andExpect(status().isCreated())
                .andExpect(jsonPath("$.evidence[0].text").value("Reach the candidate at [email] or [phone]."));
        String sent = model.prompts.get(0).userMessage();
        assertThat(sent).doesNotContain("example.org").doesNotContain("612").doesNotContain("\"yes\"")
                .doesNotContain(INTERVIEWER.toString()).doesNotContain(past.getId().toString());
    }

    @Test
    void aHiringManagerApprovesTheModelsPointsAndTheDecisionIsFinal() throws Exception {
        submit(past, INTERVIEWER, "Explained the trade-offs well.");
        String id = draft(RECRUITER);

        review(MANAGER, id, "{\"decision\": \"approve\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("approved"))
                .andExpect(jsonPath("$.review.decision").value("approved"))
                .andExpect(jsonPath("$.review.reviewer.id").value(MANAGER.toString()))
                .andExpect(jsonPath("$.review.reviewer.displayName").isString())
                .andExpect(jsonPath("$.review.reviewedAt").isString())
                .andExpect(jsonPath("$.review.edited").value(false))
                .andExpect(jsonPath("$.review.note").doesNotExist())
                .andExpect(jsonPath("$.approvedPoints", hasSize(3)))
                .andExpect(jsonPath("$.approvedPoints[0].citations").value(contains("E2")))
                .andExpect(jsonPath("$.notice").value(org.hamcrest.Matchers.startsWith("AI-assisted summary approved")));
        CandidateSummary approved = stored.get(UUID.fromString(id));
        assertThat(approved.getApprovedPoints()).isEqualTo(approved.getPoints());
        assertThat(approved.getReviewedAt()).isEqualTo(NOW_AT.truncatedTo(java.time.temporal.ChronoUnit.MICROS));

        review(ADMIN, id, "{\"decision\": \"reject\", \"note\": \"Too late.\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("summary_already_reviewed"));
        review(MANAGER, id, "{\"decision\": \"approve\"}").andExpect(status().isConflict());
        assertThat(approved.getStatus()).isEqualTo("approved");
        assertThat(approved.getReviewedBy()).isEqualTo(MANAGER);

        // The same evidence still returns the reviewed summary instead of a new draft.
        generate(RECRUITER).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("approved"));
        detail(RECRUITER, id).andExpect(jsonPath("$.review.decision").value("approved"));
        list(RECRUITER).andExpect(jsonPath("$.items[0].review.reviewer.id").value(MANAGER.toString()));
    }

    @Test
    void reviewersCanRewordPointsButOnlyCiteTheDraftsOwnEvidence() throws Exception {
        submit(past, INTERVIEWER, "Explained the trade-offs well.");
        String id = draft(RECRUITER);

        review(MANAGER, id, """
                {"decision": "approve", "points": [
                  {"text": "Too long %s", "citations": ["E1"]},
                  {"text": "Cites nothing.", "citations": []},
                  {"text": "Invented evidence.", "citations": ["E9"]},
                  {"text": "Twice.", "citations": ["E1", "E1"]},
                  {"text": "   ", "citations": ["E2"]},
                  {"text": "Hidden\u200bcharacter.", "citations": ["E2"]},
                  {"text": "Null citation.", "citations": [null]}
                ]}""".formatted("x".repeat(500)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("validation_failed"))
                .andExpect(jsonPath("$.fields[*].field").value(contains("points[0].text", "points[1].citations",
                        "points[2].citations", "points[3].citations", "points[4].text", "points[5].text",
                        "points[6].citations")));
        review(MANAGER, id, "{\"decision\": \"approve\", \"points\": []}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].field").value("points"));
        assertThat(stored.get(UUID.fromString(id)).isDraft()).isTrue();

        review(MANAGER, id, """
                {"decision": "approve", "note": "  Shortened the wording.  ", "points": [
                  {"text": "  Clear about trade-offs; rated 3 of 4 on role skills.  ", "citations": ["E1", "E2"]}
                ]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.review.edited").value(true))
                .andExpect(jsonPath("$.review.note").value("Shortened the wording."))
                .andExpect(jsonPath("$.approvedPoints", hasSize(1)))
                .andExpect(jsonPath("$.approvedPoints[0].text").value("Clear about trade-offs; rated 3 of 4 on role skills."))
                // The model's points stay as they were, next to the approved ones.
                .andExpect(jsonPath("$.points", hasSize(3)));
    }

    @Test
    void aRejectionNeedsAReasonAndHasNoPoints() throws Exception {
        submit(past, INTERVIEWER, "Explained the trade-offs well.");
        String id = draft(RECRUITER);

        review(MANAGER, id, "{\"decision\": \"reject\"}").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].field").value("note"));
        review(MANAGER, id, "{\"decision\": \"reject\", \"note\": \"   \"}")
                .andExpect(status().isUnprocessableEntity());
        review(MANAGER, id, "{\"decision\": \"reject\", \"note\": \"x\", \"points\": "
                + "[{\"text\": \"a\", \"citations\": [\"E1\"]}]}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].field").value("points"));
        review(MANAGER, id, "{\"decision\": \"reject\", \"note\": \"" + "n".repeat(1001) + "\"}")
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.fields[0].field").value("note"));
        review(MANAGER, id, "{\"decision\": \"publish\"}").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fields[0].field").value("decision"));
        review(MANAGER, id, "{}").andExpect(status().isUnprocessableEntity());
        assertThat(stored.get(UUID.fromString(id)).isDraft()).isTrue();

        review(MANAGER, id, "{\"decision\": \"reject\", \"note\": \"Point 2 overstates the ratings.\\nRegenerate after the second interview.\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("rejected"))
                .andExpect(jsonPath("$.approvedPoints").isEmpty())
                .andExpect(jsonPath("$.review.note").value("Point 2 overstates the ratings.\nRegenerate after the second interview."))
                .andExpect(jsonPath("$.notice").value(org.hamcrest.Matchers.containsString("Do not use it")));
    }

    @Test
    void onlyReviewersWhoDidNotRequestTheDraftDecide() throws Exception {
        submit(past, INTERVIEWER, "Explained the trade-offs well.");
        String byRecruiter = draft(RECRUITER);
        String approve = "{\"decision\": \"approve\"}";

        review(RECRUITER, byRecruiter, approve).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("forbidden"));
        review(INTERVIEWER, byRecruiter, approve).andExpect(status().isForbidden());
        review(STRANGER, byRecruiter, approve).andExpect(status().isNotFound());
        review(MANAGER, UUID.randomUUID(), approve).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Summary not found."));
        mvc.perform(post("/v1/organizations/{o}/applications/{a}/summaries/{s}/review", ORG, APPLICATION,
                byRecruiter).with(user(as(MANAGER))).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content(approve)).andExpect(status().isForbidden());
        mvc.perform(post("/v1/organizations/{o}/applications/{a}/summaries/{s}/review", ORG, UUID.randomUUID(),
                byRecruiter).with(csrf()).with(user(as(MANAGER)))
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(approve))
                .andExpect(status().isNotFound());

        // An admin may both request and review, but never their own draft.
        submit(past, INTERVIEWER_2, "More feedback.");
        String byAdmin = draft(ADMIN);
        review(ADMIN, byAdmin, approve).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("self_review"));
        review(ADMIN, byRecruiter, approve).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("summary_outdated"));
        review(MANAGER, byAdmin, approve).andExpect(status().isOk());
        assertThat(stored.get(UUID.fromString(byRecruiter)).isDraft()).isTrue();
    }

    @Test
    void draftsAreReviewedOnlyAgainstTheFeedbackTheyWereMadeFrom() throws Exception {
        submit(past, INTERVIEWER, "First feedback.");
        String old = draft(RECRUITER);
        submit(past, INTERVIEWER_2, "Second feedback.");

        review(MANAGER, old, "{\"decision\": \"approve\"}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("summary_outdated"));
        String fresh = draft(RECRUITER);
        review(MANAGER, fresh, "{\"decision\": \"approve\"}").andExpect(status().isOk());
        list(MANAGER).andExpect(jsonPath("$.items[*].status").value(contains("approved", "draft")));
    }

    @Test
    void aPanelMemberWhoStillOwesFeedbackCannotReviewADraftQuotingThatInterview() throws Exception {
        Interview upcoming = interview(ORG, APPLICATION, NOW_AT.plusHours(1), MANAGER, INTERVIEWER);
        storedInterviews.put(upcoming.getId(), upcoming);
        submit(upcoming, INTERVIEWER, "Early feedback on the panel.");
        String id = draft(RECRUITER);

        review(MANAGER, id, "{\"decision\": \"approve\"}").andExpect(status().isNotFound());
        submit(upcoming, MANAGER, "My own feedback.");
        // Their own submission changed the evidence, so this draft is now outdated rather than hidden.
        review(MANAGER, id, "{\"decision\": \"approve\"}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("summary_outdated"));
    }
}
