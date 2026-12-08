package com.talentforge.api.scorecard;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Submitted feedback for one application. Scorecards of an interview the
 * caller is assigned to stay hidden until the caller has submitted their own
 * (they are counted in {@code withheld}), so every interviewer forms an
 * independent opinion.
 */
public record ApplicationScorecardsResponse(UUID applicationId, List<InterviewFeedback> interviews,
        List<ScorecardResponse> scorecards, Map<String, Integer> recommendations, int withheld) {

    /** Progress for one interview: who was asked for feedback and how many have submitted. */
    public record InterviewFeedback(UUID interviewId, String title, OffsetDateTime startsAt, String status,
            int expected, int submitted, boolean withheldFromMe) {
    }
}
