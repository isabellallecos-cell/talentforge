package com.talentforge.api.privacy;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * One retention run. For a dry run the counts are what a real run would have
 * deleted at that moment; nothing was removed.
 */
public record RetentionRunResponse(UUID id, String source, UUID requestedBy, boolean dryRun, int applicationDays,
        int resumeDays, OffsetDateTime applicationsClosedBefore, OffsetDateTime resumesClosedBefore,
        Counts deleted, boolean moreDue, OffsetDateTime startedAt, OffsetDateTime finishedAt) {

    public record Counts(int applications, int resumes, int applicants) {
    }

    public record Page(List<RetentionRunResponse> items) {
    }

    static RetentionRunResponse from(PrivacyStore.RunRow row) {
        return new RetentionRunResponse(row.id(), row.source(), row.requestedBy(), row.dryRun(),
                row.applicationDays(), row.resumeDays(), row.applicationsBefore(), row.resumesBefore(),
                new Counts(row.applicationsDeleted(), row.resumesDeleted(), row.applicantsDeleted()), row.moreDue(),
                row.startedAt(), row.finishedAt());
    }
}
