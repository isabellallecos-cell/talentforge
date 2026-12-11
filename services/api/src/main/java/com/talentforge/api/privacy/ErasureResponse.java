package com.talentforge.api.privacy;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** The record of an erased applicant: IDs and counts only, nothing that identifies the person. */
public record ErasureResponse(UUID id, UUID applicantId, String reason, UUID erasedBy, OffsetDateTime erasedAt,
        Counts deleted) {

    public record Counts(int applications, int resumes, int interviews, int scorecards, int summaries) {
    }

    public record Page(List<ErasureResponse> items) {
    }

    static ErasureResponse from(PrivacyStore.ErasureRow row) {
        return new ErasureResponse(row.id(), row.applicantId(), row.reason(), row.erasedBy(), row.erasedAt(),
                new Counts(row.applicationsDeleted(), row.resumesDeleted(), row.interviewsDeleted(),
                        row.scorecardsDeleted(), row.summariesDeleted()));
    }
}
