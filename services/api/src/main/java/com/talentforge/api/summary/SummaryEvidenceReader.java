package com.talentforge.api.summary;

import com.talentforge.api.interview.Interview;
import com.talentforge.api.interview.InterviewRepository;
import com.talentforge.api.interview.InterviewStatus;
import com.talentforge.api.scorecard.Scorecard;
import com.talentforge.api.scorecard.ScorecardRepository;
import com.talentforge.api.scorecard.ScorecardStatus;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads what one caller may summarize for one application, in one read-only
 * transaction: submitted scorecards of its interviews, minus interviews the
 * caller is assigned to and still owes feedback on (the same rule as the
 * scorecard list, so a summary never shows colleagues' feedback early).
 */
@Component
public class SummaryEvidenceReader {

    private final InterviewRepository interviews;
    private final ScorecardRepository scorecards;

    public SummaryEvidenceReader(InterviewRepository interviews, ScorecardRepository scorecards) {
        this.interviews = interviews;
        this.scorecards = scorecards;
    }

    public record Snapshot(EvidencePack pack, Set<UUID> withheldInterviewIds) {
    }

    @Transactional(readOnly = true)
    public Snapshot read(UUID userId, UUID organizationId, UUID applicationId) {
        List<Interview> found =
                interviews.findByOrganizationIdAndApplicationIdOrderByStartsAtAscIdAsc(organizationId, applicationId);
        if (found.isEmpty()) {
            return new Snapshot(EvidencePack.from(List.of(), List.of()), Set.of());
        }
        Set<UUID> ids = found.stream().map(Interview::getId).collect(Collectors.toSet());
        List<Scorecard> submitted = scorecards.findByOrganizationIdAndInterviewIdIn(organizationId, ids).stream()
                .filter(card -> card.getStatus() == ScorecardStatus.SUBMITTED)
                .toList();
        Set<UUID> withheld = found.stream()
                .filter(interview -> interview.getStatus() == InterviewStatus.SCHEDULED
                        && interview.isAssigned(userId)
                        && submitted.stream().noneMatch(card -> card.getInterviewId().equals(interview.getId())
                                && card.getAuthorId().equals(userId)))
                .map(Interview::getId)
                .collect(Collectors.toSet());
        List<Interview> readable = found.stream().filter(i -> !withheld.contains(i.getId())).toList();
        return new Snapshot(EvidencePack.from(readable, submitted), Set.copyOf(withheld));
    }
}
