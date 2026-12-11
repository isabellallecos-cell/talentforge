package com.talentforge.api.summary;

import com.talentforge.api.requisition.PersonRef;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * A summary as shown to staff: the model's points with citations, the
 * evidence they point to and, once reviewed, the decision and the approved
 * points ({@code approvedPoints}, null until approved).
 */
public record CandidateSummaryResponse(UUID id, UUID applicationId, String status, PersonRef requestedBy,
        Model model, String promptVersion, String evidenceSha256, List<SummaryPoint> points,
        List<SummaryPoint> approvedPoints, List<EvidenceItem> evidence, Tokens tokens, OffsetDateTime createdAt,
        Review review, String notice) {

    static final String NOTICE = "AI-generated draft from submitted interview feedback. It is not a decision: "
            + "check every point against its cited evidence before using it.";
    static final String NOTICE_APPROVED = "AI-assisted summary approved by a reviewer. It is still not a hiring "
            + "decision: the cited feedback remains the record.";
    static final String NOTICE_REJECTED = "AI-generated draft rejected by a reviewer. Do not use it.";

    static String noticeFor(String status) {
        return switch (status) {
            case CandidateSummary.APPROVED -> NOTICE_APPROVED;
            case CandidateSummary.REJECTED -> NOTICE_REJECTED;
            default -> NOTICE;
        };
    }

    /** The reviewer's decision; {@code edited} is true when the approved points differ from the model's. */
    public record Review(String decision, PersonRef reviewer, OffsetDateTime reviewedAt, String note,
            boolean edited) {
    }

    public record Model(String name, String version) {
    }

    public record Tokens(int input, int output) {
    }

    /** Newest drafts first; {@code withheld} counts drafts hidden until the caller submits their own feedback. */
    public record Page(UUID applicationId, List<CandidateSummaryResponse> items, int withheld) {
    }
}
