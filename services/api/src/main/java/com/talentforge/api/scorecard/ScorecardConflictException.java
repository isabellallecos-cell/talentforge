package com.talentforge.api.scorecard;

/** A scorecard write that conflicts with the current state (409). */
public class ScorecardConflictException extends RuntimeException {

    private final String code;

    private ScorecardConflictException(String code, String message) {
        super(message);
        this.code = code;
    }

    public static ScorecardConflictException alreadySubmitted() {
        return new ScorecardConflictException("scorecard_submitted",
                "This scorecard is already submitted and can no longer change.");
    }

    public static ScorecardConflictException interviewCancelled() {
        return new ScorecardConflictException("interview_cancelled",
                "This interview was cancelled, so it takes no feedback.");
    }

    public static ScorecardConflictException interviewNotStarted() {
        return new ScorecardConflictException("interview_not_started",
                "Feedback can be submitted once the interview has started. You can keep a draft until then.");
    }

    public static ScorecardConflictException staleVersion() {
        return new ScorecardConflictException("stale_version",
                "This scorecard changed in another tab. Reload it and try again.");
    }

    public static ScorecardConflictException notStarted() {
        return new ScorecardConflictException("scorecard_not_started",
                "Save a draft before submitting it.");
    }

    public String getCode() {
        return code;
    }
}
