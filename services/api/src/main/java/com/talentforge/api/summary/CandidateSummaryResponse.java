package com.talentforge.api.summary;

import com.talentforge.api.requisition.PersonRef;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** A draft summary as shown to reviewers: points with citations and the evidence they point to. */
public record CandidateSummaryResponse(UUID id, UUID applicationId, String status, PersonRef requestedBy,
        Model model, String promptVersion, String evidenceSha256, List<SummaryPoint> points,
        List<EvidenceItem> evidence, Tokens tokens, OffsetDateTime createdAt, String notice) {

    static final String NOTICE = "AI-generated draft from submitted interview feedback. It is not a decision: "
            + "check every point against its cited evidence before using it.";

    public record Model(String name, String version) {
    }

    public record Tokens(int input, int output) {
    }

    /** Newest drafts first; {@code withheld} counts drafts hidden until the caller submits their own feedback. */
    public record Page(UUID applicationId, List<CandidateSummaryResponse> items, int withheld) {
    }
}
