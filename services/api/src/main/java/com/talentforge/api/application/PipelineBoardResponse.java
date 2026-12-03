package com.talentforge.api.application;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One posting's applications for the pipeline board. {@code counts} has every
 * stage (zero included) for the whole posting, whatever {@code stage} filter
 * was asked for. Cards carry the applicant's name only; contact details stay
 * on the application page.
 */
public record PipelineBoardResponse(PostingSummary posting, Map<String, Long> counts, List<Card> applications,
        boolean truncated) {

    public record PostingSummary(UUID id, String title, String status) {
    }

    public record Card(UUID id, ApplicantName applicant, String stage, OffsetDateTime stageChangedAt,
            OffsetDateTime submittedAt, long version, List<String> allowedStages) {
    }

    public record ApplicantName(UUID id, String fullName) {
    }
}
