package com.talentforge.api.interview;

/** A schedule or cancel request that conflicts with the current state (409). */
public class InterviewConflictException extends RuntimeException {

    private final String code;

    private InterviewConflictException(String code, String message) {
        super(message);
        this.code = code;
    }

    public static InterviewConflictException applicationNotSchedulable(String stage) {
        return new InterviewConflictException("application_not_schedulable",
                "Interviews can only be scheduled while the application is in screening, interview or offer"
                        + " (it is " + stage + ").");
    }

    public static InterviewConflictException notScheduled() {
        return new InterviewConflictException("interview_not_scheduled", "This interview is already cancelled.");
    }

    public static InterviewConflictException staleVersion() {
        return new InterviewConflictException("stale_version",
                "Someone else changed this interview. Reload it and try again.");
    }

    public String getCode() {
        return code;
    }
}
