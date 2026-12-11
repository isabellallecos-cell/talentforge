package com.talentforge.api.summary;

import org.springframework.http.HttpStatus;

/** A summary request that cannot be served in the current state. */
public class SummaryRequestException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    private SummaryRequestException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static SummaryRequestException noEvidence() {
        return new SummaryRequestException(HttpStatus.CONFLICT, "no_evidence",
                "There is no submitted interview feedback for this application yet, so there is nothing to summarize.");
    }

    public static SummaryRequestException budgetExceeded() {
        return new SummaryRequestException(HttpStatus.TOO_MANY_REQUESTS, "budget_exceeded",
                "Today's summary budget for this organization is used up. Try again tomorrow (UTC).");
    }

    public static SummaryRequestException selfReview() {
        return new SummaryRequestException(HttpStatus.FORBIDDEN, "self_review",
                "You asked for this summary, so someone else has to review it.");
    }

    public static SummaryRequestException alreadyReviewed(String status) {
        return new SummaryRequestException(HttpStatus.CONFLICT, "summary_already_reviewed",
                "This summary was already " + status + ". A review decision is final.");
    }

    public static SummaryRequestException outdated() {
        return new SummaryRequestException(HttpStatus.CONFLICT, "summary_outdated",
                "Interview feedback changed after this draft was made. Generate a new draft and review that one.");
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
