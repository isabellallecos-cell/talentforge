package com.talentforge.api.privacy;

import org.springframework.http.HttpStatus;

/** A privacy request that cannot be served in the current state. */
public class PrivacyRequestException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    private PrivacyRequestException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static PrivacyRequestException applicantNotFound() {
        return new PrivacyRequestException(HttpStatus.NOT_FOUND, "not_found", "Applicant not found.");
    }

    public static PrivacyRequestException stalePolicy() {
        return new PrivacyRequestException(HttpStatus.CONFLICT, "stale_version",
                "Someone else changed the retention policy. Reload it and try again.");
    }

    public static PrivacyRequestException runInProgress() {
        return new PrivacyRequestException(HttpStatus.CONFLICT, "retention_run_in_progress",
                "A retention run for this organization is already in progress. Try again in a moment.");
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
