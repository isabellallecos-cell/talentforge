package com.talentforge.api.summary;

import com.talentforge.api.interview.Interview;
import com.talentforge.api.interview.InterviewFormat;
import com.talentforge.api.scorecard.Recommendation;
import com.talentforge.api.scorecard.Scorecard;
import com.talentforge.api.scorecard.ScorecardCriterion;
import com.talentforge.api.scorecard.ScorecardRating;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.test.util.ReflectionTestUtils;

/** Interviews and submitted scorecards for summary tests. */
final class SummaryFixtures {

    private SummaryFixtures() {
    }

    static Interview interview(UUID org, UUID application, OffsetDateTime startsAt, UUID... interviewers) {
        Interview interview = new Interview(org, application, "Technical interview", InterviewFormat.VIDEO, null,
                startsAt, startsAt.plusHours(1), "Europe/Madrid", List.of(interviewers), interviewers[0],
                startsAt.minusDays(7));
        ReflectionTestUtils.setField(interview, "version", 0L);
        return interview;
    }

    static Scorecard submitted(Interview interview, UUID author, OffsetDateTime at, String summary,
            ScorecardRating... ratings) {
        Scorecard card = new Scorecard(interview.getOrganizationId(), interview.getId(), author, at.minusHours(1));
        card.edit(Recommendation.YES, summary, List.of(ratings), at.minusHours(1));
        card.submit(at);
        ReflectionTestUtils.setField(card, "version", 1L);
        return card;
    }

    static ScorecardRating rating(ScorecardCriterion criterion, int value, String notes) {
        return new ScorecardRating(criterion, value, notes);
    }
}
