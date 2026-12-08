package com.talentforge.api.scorecard;

import com.talentforge.api.access.OrganizationAccess;
import com.talentforge.api.access.Permission;
import com.talentforge.api.application.ApplicationNotFoundException;
import com.talentforge.api.application.ApplicationRepository;
import com.talentforge.api.identity.UserAccount;
import com.talentforge.api.identity.UserAccountRepository;
import com.talentforge.api.interview.Interview;
import com.talentforge.api.interview.InterviewNotFoundException;
import com.talentforge.api.interview.InterviewRepository;
import com.talentforge.api.interview.InterviewStatus;
import com.talentforge.api.requisition.PersonRef;
import com.talentforge.api.scorecard.ApplicationScorecardsResponse.InterviewFeedback;
import com.talentforge.api.scorecard.SaveScorecardRequest.RatingInput;
import com.talentforge.api.web.ApiError.FieldIssue;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Structured interview feedback. Each assigned interviewer keeps a private
 * draft and submits it once; staff read submitted scorecards per application.
 * Logs carry IDs and counts only, never feedback text or names.
 */
@Service
public class ScorecardService {

    private static final Logger log = LoggerFactory.getLogger(ScorecardService.class);

    static final String NOT_STARTED = "not_started";

    private final OrganizationAccess access;
    private final ScorecardRepository scorecards;
    private final InterviewRepository interviews;
    private final ApplicationRepository applications;
    private final UserAccountRepository users;
    private final Clock clock;

    public ScorecardService(OrganizationAccess access, ScorecardRepository scorecards,
            InterviewRepository interviews, ApplicationRepository applications, UserAccountRepository users,
            Clock clock) {
        this.access = access;
        this.scorecards = scorecards;
        this.interviews = interviews;
        this.applications = applications;
        this.users = users;
        this.clock = clock;
    }

    public static ScorecardTemplateResponse template() {
        return new ScorecardTemplateResponse(
                Arrays.stream(ScorecardCriterion.values())
                        .map(c -> new ScorecardTemplateResponse.Criterion(c.key(), c.label(), c.description()))
                        .toList(),
                List.of(new ScorecardTemplateResponse.Option("1", "Does not meet"),
                        new ScorecardTemplateResponse.Option("2", "Partly meets"),
                        new ScorecardTemplateResponse.Option("3", "Meets"),
                        new ScorecardTemplateResponse.Option("4", "Exceeds")),
                Arrays.stream(Recommendation.values())
                        .map(r -> new ScorecardTemplateResponse.Option(r.key(), r.label()))
                        .toList());
    }

    @Transactional(readOnly = true)
    public ScorecardResponse mine(UUID userId, UUID organizationId, UUID interviewId) {
        Interview interview = assignedInterview(userId, organizationId, interviewId);
        return scorecards.findByOrganizationIdAndInterviewIdAndAuthorId(organizationId, interviewId, userId)
                .map(card -> toResponse(card, interview, Map.of(userId, displayName(userId))))
                .orElseGet(() -> new ScorecardResponse(null, interviewId, interview.getApplicationId(),
                        new PersonRef(userId, displayName(userId)), NOT_STARTED, null, null, List.of(),
                        missing(null, null, List.of()), null, null, null));
    }

    @Transactional
    public ScorecardResponse saveDraft(UUID userId, UUID organizationId, UUID interviewId,
            SaveScorecardRequest request) {
        Interview interview = assignedInterview(userId, organizationId, interviewId);
        Optional<Scorecard> existing =
                scorecards.findByOrganizationIdAndInterviewIdAndAuthorId(organizationId, interviewId, userId);
        if (existing.map(card -> card.getStatus() == ScorecardStatus.SUBMITTED).orElse(false)) {
            throw ScorecardConflictException.alreadySubmitted();
        }
        if (interview.getStatus() == InterviewStatus.CANCELLED) {
            throw ScorecardConflictException.interviewCancelled();
        }
        Long current = existing.map(Scorecard::getVersion).orElse(null);
        if (!java.util.Objects.equals(current, request.version())) {
            throw ScorecardConflictException.staleVersion();
        }
        Draft draft = validate(request);
        OffsetDateTime now = now();
        Scorecard card = existing.orElseGet(() -> new Scorecard(organizationId, interviewId, userId, now));
        card.edit(draft.recommendation(), draft.summary(), draft.ratings(), now);
        try {
            card = scorecards.saveAndFlush(card);
        } catch (ObjectOptimisticLockingFailureException | DataIntegrityViolationException e) {
            // Another tab saved first (a newer version, or the first draft of this interviewer).
            throw ScorecardConflictException.staleVersion();
        }
        log.info("scorecard {} draft saved ({} rating(s)) by user {} for interview {} in organization {}",
                card.getId(), draft.ratings().size(), userId, interviewId, organizationId);
        return toResponse(card, interview, Map.of(userId, displayName(userId)));
    }

    @Transactional
    public ScorecardResponse submit(UUID userId, UUID organizationId, UUID interviewId,
            SubmitScorecardRequest request) {
        Interview interview = assignedInterview(userId, organizationId, interviewId);
        Scorecard card = scorecards.findByOrganizationIdAndInterviewIdAndAuthorId(organizationId, interviewId, userId)
                .orElseThrow(ScorecardConflictException::notStarted);
        if (card.getStatus() == ScorecardStatus.SUBMITTED) {
            throw ScorecardConflictException.alreadySubmitted();
        }
        if (!card.getVersion().equals(request.version())) {
            throw ScorecardConflictException.staleVersion();
        }
        if (interview.getStatus() == InterviewStatus.CANCELLED) {
            throw ScorecardConflictException.interviewCancelled();
        }
        OffsetDateTime now = now();
        if (interview.getStartsAt().isAfter(now)) {
            throw ScorecardConflictException.interviewNotStarted();
        }
        List<String> missing = missing(card.getRecommendation(), card.getSummary(), card.getRatings());
        if (!missing.isEmpty()) {
            throw new ScorecardValidationException(missing.stream()
                    .map(field -> new FieldIssue(field, "is required before submitting"))
                    .toList());
        }
        card.submit(now);
        try {
            card = scorecards.saveAndFlush(card);
        } catch (ObjectOptimisticLockingFailureException e) {
            throw ScorecardConflictException.staleVersion();
        }
        log.info("scorecard {} submitted by user {} for interview {} in organization {}", card.getId(), userId,
                interviewId, organizationId);
        return toResponse(card, interview, Map.of(userId, displayName(userId)));
    }

    @Transactional(readOnly = true)
    public ApplicationScorecardsResponse forApplication(UUID userId, UUID organizationId, UUID applicationId) {
        access.require(userId, organizationId, Permission.CANDIDATES_VIEW);
        if (!applications.existsByOrganizationIdAndId(organizationId, applicationId)) {
            throw new ApplicationNotFoundException();
        }
        List<Interview> found =
                interviews.findByOrganizationIdAndApplicationIdOrderByStartsAtAscIdAsc(organizationId, applicationId);
        Map<UUID, Interview> byId = found.stream()
                .collect(Collectors.toMap(Interview::getId, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        List<Scorecard> cards = found.isEmpty()
                ? List.of()
                : scorecards.findByOrganizationIdAndInterviewIdIn(organizationId, byId.keySet());
        Map<UUID, List<Scorecard>> submittedByInterview = cards.stream()
                .filter(card -> card.getStatus() == ScorecardStatus.SUBMITTED)
                .collect(Collectors.groupingBy(Scorecard::getInterviewId));

        List<InterviewFeedback> feedback = new ArrayList<>();
        List<Scorecard> visible = new ArrayList<>();
        int withheld = 0;
        for (Interview interview : found) {
            List<Scorecard> submitted = submittedByInterview.getOrDefault(interview.getId(), List.of());
            boolean mineSubmitted = submitted.stream().anyMatch(card -> card.getAuthorId().equals(userId));
            // An interviewer who still owes feedback does not see colleagues' scorecards for that interview.
            boolean hidden = interview.isAssigned(userId) && !mineSubmitted
                    && interview.getStatus() == InterviewStatus.SCHEDULED;
            if (hidden) {
                withheld += submitted.size();
            } else {
                visible.addAll(submitted);
            }
            int expected = interview.getStatus() == InterviewStatus.SCHEDULED
                    ? interview.getInterviewers().size()
                    : submitted.size();
            feedback.add(new InterviewFeedback(interview.getId(), interview.getTitle(),
                    interview.getStartsAt().withOffsetSameInstant(ZoneOffset.UTC), interview.getStatus().dbValue(),
                    expected, submitted.size(), hidden));
        }

        Set<UUID> authorIds = visible.stream().map(Scorecard::getAuthorId).collect(Collectors.toSet());
        Map<UUID, String> names = names(authorIds);
        List<ScorecardResponse> responses = visible.stream()
                .sorted(Comparator.comparing(Scorecard::getSubmittedAt).thenComparing(Scorecard::getId))
                .map(card -> toResponse(card, byId.get(card.getInterviewId()), names))
                .toList();
        Map<Recommendation, Integer> counts = new EnumMap<>(Recommendation.class);
        Arrays.stream(Recommendation.values()).forEach(r -> counts.put(r, 0));
        visible.forEach(card -> counts.merge(card.getRecommendation(), 1, Integer::sum));
        Map<String, Integer> recommendations = new LinkedHashMap<>();
        counts.forEach((r, n) -> recommendations.put(r.key(), n));
        return new ApplicationScorecardsResponse(applicationId, feedback, responses, recommendations, withheld);
    }

    /**
     * The interview, if the caller may write feedback for it: the
     * {@code scorecards:submit} permission (else 403) and an assignment to
     * this interview (else 404, the same as an unknown interview).
     */
    private Interview assignedInterview(UUID userId, UUID organizationId, UUID interviewId) {
        access.require(userId, organizationId, Permission.SCORECARDS_SUBMIT);
        Interview interview = interviews.findByOrganizationIdAndId(organizationId, interviewId)
                .orElseThrow(InterviewNotFoundException::new);
        if (!interview.isAssigned(userId)) {
            log.info("scorecard for interview {} refused: user {} is not assigned in organization {}", interviewId,
                    userId, organizationId);
            throw new InterviewNotFoundException();
        }
        return interview;
    }

    private record Draft(Recommendation recommendation, String summary, List<ScorecardRating> ratings) {
    }

    private static Draft validate(SaveScorecardRequest request) {
        List<FieldIssue> issues = new ArrayList<>();
        Recommendation recommendation = null;
        if (request.recommendation() != null) {
            recommendation = Recommendation.parse(request.recommendation()).orElse(null);
            if (recommendation == null) {
                issues.add(new FieldIssue("recommendation", "must be one of strong_no, no, yes, strong_yes"));
            }
        }
        List<ScorecardRating> ratings = new ArrayList<>();
        Set<ScorecardCriterion> seen = new HashSet<>();
        for (int i = 0; i < request.ratings().size(); i++) {
            RatingInput input = request.ratings().get(i);
            String field = "ratings[" + i + "]";
            Optional<ScorecardCriterion> criterion = ScorecardCriterion.parse(input.criterion());
            if (criterion.isEmpty()) {
                issues.add(new FieldIssue(field + ".criterion",
                        "must be one of role_skills, problem_solving, communication, collaboration"));
                continue;
            }
            if (!seen.add(criterion.get())) {
                issues.add(new FieldIssue(field + ".criterion", "must not rate the same criterion twice"));
                continue;
            }
            if (input.rating() < 1 || input.rating() > 4) {
                issues.add(new FieldIssue(field + ".rating", "must be from 1 to 4"));
                continue;
            }
            ratings.add(new ScorecardRating(criterion.get(), input.rating(), blankToNull(input.notes())));
        }
        if (!issues.isEmpty()) {
            issues.sort(Comparator.comparing(FieldIssue::field));
            throw new ScorecardValidationException(issues);
        }
        ratings.sort(Comparator.comparing(ScorecardRating::getCriterion));
        return new Draft(recommendation, blankToNull(request.summary()), ratings);
    }

    /** What still blocks submitting, as field names: unrated criteria, then recommendation, then summary. */
    static List<String> missing(Recommendation recommendation, String summary, List<ScorecardRating> ratings) {
        Set<ScorecardCriterion> rated = ratings.stream().map(ScorecardRating::getCriterion)
                .collect(Collectors.toSet());
        List<String> missing = new ArrayList<>();
        for (ScorecardCriterion criterion : ScorecardCriterion.values()) {
            if (!rated.contains(criterion)) {
                missing.add("ratings." + criterion.key());
            }
        }
        if (recommendation == null) {
            missing.add("recommendation");
        }
        if (summary == null) {
            missing.add("summary");
        }
        return missing;
    }

    private ScorecardResponse toResponse(Scorecard card, Interview interview, Map<UUID, String> names) {
        List<ScorecardResponse.Rating> ratings = card.getRatings().stream()
                .map(r -> new ScorecardResponse.Rating(r.getCriterion().key(), r.getCriterion().label(),
                        r.getRating(), r.getNotes()))
                .toList();
        List<String> missing = card.getStatus() == ScorecardStatus.SUBMITTED
                ? List.of()
                : missing(card.getRecommendation(), card.getSummary(), card.getRatings());
        return new ScorecardResponse(card.getId(), card.getInterviewId(),
                interview == null ? null : interview.getApplicationId(),
                new PersonRef(card.getAuthorId(), names.get(card.getAuthorId())), card.getStatus().dbValue(),
                card.getRecommendation() == null ? null : card.getRecommendation().key(), card.getSummary(),
                ratings, missing, card.getSubmittedAt(), card.getUpdatedAt(), card.getVersion());
    }

    private String displayName(UUID userId) {
        return names(Set.of(userId)).get(userId);
    }

    private Map<UUID, String> names(Set<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return users.findAllById(ids).stream()
                .collect(Collectors.toMap(UserAccount::getId, UserAccount::getDisplayName, (a, b) -> a));
    }

    private OffsetDateTime now() {
        // PostgreSQL keeps microseconds; truncate so responses match what a reload returns.
        return OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }
}
