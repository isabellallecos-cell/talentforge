package com.talentforge.api.application;

import com.talentforge.api.access.OrganizationAccess;
import com.talentforge.api.access.Permission;
import com.talentforge.api.application.PipelineBoardResponse.ApplicantName;
import com.talentforge.api.application.PipelineBoardResponse.Card;
import com.talentforge.api.application.PipelineBoardResponse.PostingSummary;
import com.talentforge.api.identity.Role;
import com.talentforge.api.posting.JobPosting;
import com.talentforge.api.posting.JobPostingRepository;
import com.talentforge.api.posting.PostingNotFoundException;
import com.talentforge.api.web.ApiError.FieldIssue;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Builds the pipeline board for one posting: per-stage counts plus the
 * applications (optionally one stage), longest in their stage first. Needs
 * {@code candidates:view}; {@code allowedStages} is empty for callers who
 * cannot move applications.
 */
@Service
public class PipelineBoardService {

    /** The board shows at most this many cards; {@code truncated} says when there are more. */
    static final int MAX_CARDS = 500;

    private final OrganizationAccess access;
    private final JobPostingRepository postings;
    private final ApplicationRepository applications;
    private final ApplicantRepository applicants;

    public PipelineBoardService(OrganizationAccess access, JobPostingRepository postings,
            ApplicationRepository applications, ApplicantRepository applicants) {
        this.access = access;
        this.postings = postings;
        this.applications = applications;
        this.applicants = applicants;
    }

    @Transactional(readOnly = true)
    public PipelineBoardResponse board(UUID userId, UUID organizationId, UUID postingId, String stageFilter) {
        Role role = access.require(userId, organizationId, Permission.CANDIDATES_VIEW);
        ApplicationStage stage = null;
        if (stageFilter != null) {
            stage = ApplicationStage.parse(stageFilter).orElseThrow(() -> new ApplicationValidationException(
                    new FieldIssue("stage", "must be one of " + Arrays.stream(ApplicationStage.values())
                            .map(ApplicationStage::dbValue).collect(Collectors.joining(", ")))));
        }
        JobPosting posting = postings.findByOrganizationIdAndId(organizationId, postingId)
                .orElseThrow(() -> new PostingNotFoundException(postingId));

        Map<String, Long> counts = new LinkedHashMap<>();
        for (ApplicationStage s : ApplicationStage.values()) {
            counts.put(s.dbValue(), 0L);
        }
        for (ApplicationRepository.StageCount c : applications.countByStage(organizationId, postingId)) {
            counts.put(c.getStage().dbValue(), c.getTotal());
        }

        Limit limit = Limit.of(MAX_CARDS + 1);
        List<Application> found = stage == null
                ? applications.findByOrganizationIdAndJobPostingIdOrderByStageChangedAtAscIdAsc(organizationId,
                        postingId, limit)
                : applications.findByOrganizationIdAndJobPostingIdAndStageOrderByStageChangedAtAscIdAsc(
                        organizationId, postingId, stage, limit);
        boolean truncated = found.size() > MAX_CARDS;
        if (truncated) {
            found = found.subList(0, MAX_CARDS);
        }

        Map<UUID, Applicant> people = applicants.findAllById(
                        found.stream().map(Application::getApplicantId).collect(Collectors.toSet()))
                .stream()
                .filter(a -> a.getOrganizationId().equals(organizationId))
                .collect(Collectors.toMap(Applicant::getId, Function.identity()));
        List<Card> cards = found.stream().map(a -> {
            Applicant person = people.get(a.getApplicantId());
            if (person == null) {
                throw new IllegalStateException("Applicant missing for application " + a.getId());
            }
            List<String> allowed = ApplicationPipeline.allowedTargets(a.getStage(), role).stream()
                    .map(ApplicationStage::dbValue)
                    .toList();
            return new Card(a.getId(), new ApplicantName(person.getId(), person.getFullName()),
                    a.getStage().dbValue(), a.getStageChangedAt(), a.getSubmittedAt(), a.getVersion(), allowed);
        }).toList();

        return new PipelineBoardResponse(
                new PostingSummary(posting.getId(), posting.getTitle(), posting.getStatus().dbValue()), counts,
                cards, truncated);
    }
}
