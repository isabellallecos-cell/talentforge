package com.talentforge.api.interview;

/**
 * Unknown interview, another organization's interview, or one the caller is
 * not allowed to see (same answer for all three).
 */
public class InterviewNotFoundException extends RuntimeException {

    public InterviewNotFoundException() {
        super("Interview not found");
    }
}
