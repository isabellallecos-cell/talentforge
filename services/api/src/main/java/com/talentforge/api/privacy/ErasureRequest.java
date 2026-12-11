package com.talentforge.api.privacy;

/** Why the applicant is erased: {@code applicant_request}, {@code duplicate} or {@code entered_in_error}. */
public record ErasureRequest(String reason) {
}
