package com.talentforge.api.summary;

import com.talentforge.api.access.OrganizationAccess;
import com.talentforge.api.access.Permission;
import com.talentforge.api.application.ApplicationNotFoundException;
import com.talentforge.api.application.ApplicationRepository;
import com.talentforge.api.identity.UserAccount;
import com.talentforge.api.identity.UserAccountRepository;
import com.talentforge.api.requisition.PersonRef;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Draft summaries of interview feedback. Facts are gathered with ordinary
 * code ({@link SummaryEvidenceReader}), the model sees only cleaned evidence,
 * its output must cite that evidence ({@link SummaryOutputParser}) and the
 * result is stored as a draft that changes nothing else. Logs carry IDs,
 * counts and codes only, never feedback or model text.
 */
@Service
public class CandidateSummaryService {

    private static final Logger log = LoggerFactory.getLogger(CandidateSummaryService.class);
    static final int LIST_LIMIT = 20;

    private final OrganizationAccess access;
    private final ApplicationRepository applications;
    private final SummaryEvidenceReader reader;
    private final SummaryPrompts prompts;
    private final SummaryModel model;
    private final SummaryOutputParser parser;
    private final CandidateSummaryRepository summaries;
    private final UserAccountRepository users;
    private final Clock clock;
    private final long dailyTokenBudget;

    public CandidateSummaryService(OrganizationAccess access, ApplicationRepository applications,
            SummaryEvidenceReader reader, SummaryPrompts prompts, SummaryModel model, SummaryOutputParser parser,
            CandidateSummaryRepository summaries, UserAccountRepository users, Clock clock,
            @Value("${talentforge.ai.daily-token-budget:200000}") long dailyTokenBudget) {
        this.access = access;
        this.applications = applications;
        this.reader = reader;
        this.prompts = prompts;
        this.model = model;
        this.parser = parser;
        this.summaries = summaries;
        this.users = users;
        this.clock = clock;
        this.dailyTokenBudget = dailyTokenBudget;
    }

    public record Generated(CandidateSummaryResponse summary, boolean created) {
    }

    /**
     * Creates a draft, or returns the existing one when the same evidence was
     * already summarized with the same model and prompt ({@code created} false).
     * Not transactional on purpose: the model call runs outside any database
     * transaction; the unique key settles concurrent requests.
     */
    public Generated generate(UUID userId, UUID organizationId, UUID applicationId) {
        access.require(userId, organizationId, Permission.CANDIDATES_MANAGE);
        requireApplication(organizationId, applicationId);
        EvidencePack pack = reader.read(userId, organizationId, applicationId).pack();
        if (pack.isEmpty()) {
            throw SummaryRequestException.noEvidence();
        }
        var existing = findSame(organizationId, applicationId, pack);
        if (existing.isPresent()) {
            log.info("summary {} reused for application {} in organization {}", existing.get().getId(),
                    applicationId, organizationId);
            return new Generated(toResponse(existing.get()), false);
        }
        OffsetDateTime now = now();
        OffsetDateTime dayStart = LocalDate.ofInstant(now.toInstant(), ZoneOffset.UTC).atStartOfDay()
                .atOffset(ZoneOffset.UTC);
        if (summaries.tokensUsedSince(organizationId, dayStart) >= dailyTokenBudget) {
            log.warn("summary for application {} refused: daily token budget used in organization {}",
                    applicationId, organizationId);
            throw SummaryRequestException.budgetExceeded();
        }

        SummaryModel.Reply reply;
        try {
            reply = model.draft(prompts.build(pack));
        } catch (ModelUnavailableException e) {
            log.warn("summary for application {} in organization {}: model {} unavailable", applicationId,
                    organizationId, model.name());
            throw e;
        } catch (RuntimeException e) {
            // The class name only: provider messages can echo the prompt.
            log.warn("summary for application {} in organization {}: model {} failed ({})", applicationId,
                    organizationId, model.name(), e.getClass().getSimpleName());
            throw new ModelUnavailableException("The summary model failed.");
        }
        List<SummaryPoint> points;
        try {
            points = parser.parse(reply.json(), pack.ids());
        } catch (InvalidModelOutputException e) {
            log.warn("summary for application {} in organization {}: model {} output refused {}", applicationId,
                    organizationId, model.name(), e.getCodes());
            throw e;
        }

        CandidateSummary draft = new CandidateSummary(organizationId, applicationId, userId, model.name(),
                model.version(), SummaryPrompts.VERSION, pack, points, reply.inputTokens(), reply.outputTokens(),
                now);
        try {
            draft = summaries.saveAndFlush(draft);
        } catch (DataIntegrityViolationException e) {
            // A concurrent request stored the same draft first.
            CandidateSummary first = findSame(organizationId, applicationId, pack).orElseThrow(() -> e);
            return new Generated(toResponse(first), false);
        }
        log.info("summary {} drafted for application {} in organization {}: {} point(s), {} evidence item(s){}, "
                + "model {} {}, {} + {} tokens", draft.getId(), applicationId, organizationId, points.size(),
                pack.items().size(), pack.truncated() ? " (truncated)" : "", model.name(), model.version(),
                draft.getInputTokens(), draft.getOutputTokens());
        return new Generated(toResponse(draft), true);
    }

    public CandidateSummaryResponse.Page list(UUID userId, UUID organizationId, UUID applicationId) {
        access.require(userId, organizationId, Permission.CANDIDATES_VIEW);
        requireApplication(organizationId, applicationId);
        Set<UUID> withheld = reader.read(userId, organizationId, applicationId).withheldInterviewIds();
        List<CandidateSummary> found = summaries.findByOrganizationIdAndApplicationIdOrderByCreatedAtDescIdDesc(
                organizationId, applicationId, Limit.of(LIST_LIMIT));
        List<CandidateSummary> visible = found.stream().filter(s -> readable(s, withheld)).toList();
        Map<UUID, String> names = names(visible.stream().flatMap(CandidateSummaryService::people)
                .collect(Collectors.toSet()));
        return new CandidateSummaryResponse.Page(applicationId,
                visible.stream().map(s -> toResponse(s, names)).toList(), found.size() - visible.size());
    }

    public CandidateSummaryResponse get(UUID userId, UUID organizationId, UUID applicationId, UUID summaryId) {
        access.require(userId, organizationId, Permission.CANDIDATES_VIEW);
        requireApplication(organizationId, applicationId);
        CandidateSummary summary = summaries.findByOrganizationIdAndApplicationIdAndId(organizationId,
                applicationId, summaryId).orElseThrow(SummaryNotFoundException::new);
        Set<UUID> withheld = reader.read(userId, organizationId, applicationId).withheldInterviewIds();
        if (!readable(summary, withheld)) {
            throw new SummaryNotFoundException();
        }
        return toResponse(summary);
    }

    /**
     * Records a reviewer's decision on a draft, once. The summary row is
     * locked, so of two concurrent reviewers one decides and the other gets
     * 409 {@code summary_already_reviewed}. Order of checks: permission,
     * application, summary readable by the reviewer (else 404), not the
     * requester (403 {@code self_review}), still a draft (409), request valid
     * (422), evidence unchanged since the draft (409 {@code summary_outdated}).
     * Nothing about the application, its stage or scorecards changes.
     */
    @Transactional
    public CandidateSummaryResponse review(UUID userId, UUID organizationId, UUID applicationId, UUID summaryId,
            ReviewSummaryRequest request) {
        access.require(userId, organizationId, Permission.SUMMARIES_REVIEW);
        requireApplication(organizationId, applicationId);
        CandidateSummary summary = summaries.findForReview(organizationId, applicationId, summaryId)
                .orElseThrow(SummaryNotFoundException::new);
        SummaryEvidenceReader.Snapshot current = reader.read(userId, organizationId, applicationId);
        if (!readable(summary, current.withheldInterviewIds())) {
            throw new SummaryNotFoundException();
        }
        if (summary.getRequestedBy().equals(userId)) {
            log.info("summary {} review refused: requester {} cannot review it", summaryId, userId);
            throw SummaryRequestException.selfReview();
        }
        if (!summary.isDraft()) {
            log.info("summary {} review refused: already {}", summaryId, summary.getStatus());
            throw SummaryRequestException.alreadyReviewed(summary.getStatus());
        }
        SummaryReviewValidator.Decision decision = SummaryReviewValidator.validate(request,
                EvidencePack.ids(summary.getEvidence()));
        if (!current.pack().sha256().equals(summary.getEvidenceSha256())) {
            log.info("summary {} review refused: evidence changed since the draft", summaryId);
            throw SummaryRequestException.outdated();
        }
        OffsetDateTime now = now();
        if (decision.approve()) {
            summary.approve(userId, decision.points() == null ? summary.getPoints() : decision.points(),
                    decision.note(), now);
        } else {
            summary.reject(userId, decision.note(), now);
        }
        summary = summaries.saveAndFlush(summary);
        log.info("summary {} {} by {} for application {} in organization {} (edited: {}, note: {})",
                summary.getId(), summary.getStatus(), userId, applicationId, organizationId, summary.isEdited(),
                decision.note() != null);
        return toResponse(summary);
    }

    /** A draft that quotes feedback from an interview the caller still owes feedback on stays hidden. */
    private static boolean readable(CandidateSummary summary, Set<UUID> withheldInterviewIds) {
        return Collections.disjoint(EvidencePack.interviewIds(summary.getEvidence()), withheldInterviewIds);
    }

    private java.util.Optional<CandidateSummary> findSame(UUID organizationId, UUID applicationId,
            EvidencePack pack) {
        return summaries.findByOrganizationIdAndApplicationIdAndEvidenceSha256AndModelNameAndModelVersionAndPromptVersion(
                organizationId, applicationId, pack.sha256(), model.name(), model.version(), SummaryPrompts.VERSION);
    }

    private void requireApplication(UUID organizationId, UUID applicationId) {
        if (!applications.existsByOrganizationIdAndId(organizationId, applicationId)) {
            throw new ApplicationNotFoundException();
        }
    }

    private static java.util.stream.Stream<UUID> people(CandidateSummary summary) {
        return summary.getReviewedBy() == null
                ? java.util.stream.Stream.of(summary.getRequestedBy())
                : java.util.stream.Stream.of(summary.getRequestedBy(), summary.getReviewedBy());
    }

    private CandidateSummaryResponse toResponse(CandidateSummary summary) {
        return toResponse(summary, names(people(summary).collect(Collectors.toSet())));
    }

    private static CandidateSummaryResponse toResponse(CandidateSummary summary, Map<UUID, String> names) {
        CandidateSummaryResponse.Review review = summary.isDraft() ? null : new CandidateSummaryResponse.Review(
                summary.getStatus(), new PersonRef(summary.getReviewedBy(), names.get(summary.getReviewedBy())),
                summary.getReviewedAt(), summary.getReviewNote(), summary.isEdited());
        return new CandidateSummaryResponse(summary.getId(), summary.getApplicationId(), summary.getStatus(),
                new PersonRef(summary.getRequestedBy(), names.get(summary.getRequestedBy())),
                new CandidateSummaryResponse.Model(summary.getModelName(), summary.getModelVersion()),
                summary.getPromptVersion(), summary.getEvidenceSha256(), summary.getPoints(),
                summary.getApprovedPoints(), summary.getEvidence(),
                new CandidateSummaryResponse.Tokens(summary.getInputTokens(), summary.getOutputTokens()),
                summary.getCreatedAt(), review, CandidateSummaryResponse.noticeFor(summary.getStatus()));
    }

    private Map<UUID, String> names(Set<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return users.findAllById(ids).stream()
                .collect(Collectors.toMap(UserAccount::getId, UserAccount::getDisplayName, (a, b) -> a));
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    }
}
