package com.talentforge.api.scorecard;

import com.talentforge.api.requisition.PersonRef;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * A scorecard as its author or a staff reader sees it. For an interviewer who
 * has not started one, {@code status} is {@code not_started} and {@code id}
 * and {@code version} are null.
 */
public record ScorecardResponse(UUID id, UUID interviewId, UUID applicationId, PersonRef author, String status,
        String recommendation, String summary, List<Rating> ratings, List<String> missing,
        OffsetDateTime submittedAt, OffsetDateTime updatedAt, Long version) {

    public record Rating(String criterion, String label, int rating, String notes) {
    }
}
