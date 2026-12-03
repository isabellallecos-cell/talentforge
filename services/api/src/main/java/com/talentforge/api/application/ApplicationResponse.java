package com.talentforge.api.application;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * An application as recruiters see it. {@code allowedStages} lists the moves
 * the caller can make now; the web app offers exactly these.
 */
public record ApplicationResponse(UUID id, UUID organizationId, UUID jobPostingId, ApplicantSummary applicant,
        String stage, OffsetDateTime stageChangedAt, String source, String coverLetter, OffsetDateTime submittedAt,
        OffsetDateTime updatedAt, long version, List<String> allowedStages) {

    public record ApplicantSummary(UUID id, String fullName, String email, String phone) {
    }
}
