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

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
