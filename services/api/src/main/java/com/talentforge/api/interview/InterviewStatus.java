package com.talentforge.api.interview;

import java.util.Arrays;

/** A scheduled interview can be cancelled once; cancelled interviews stay in the history. */
public enum InterviewStatus {
    SCHEDULED("scheduled"),
    CANCELLED("cancelled");

    private final String dbValue;

    InterviewStatus(String dbValue) {
        this.dbValue = dbValue;
    }

    public String dbValue() {
        return dbValue;
    }

    public static InterviewStatus fromDbValue(String value) {
        return Arrays.stream(values()).filter(s -> s.dbValue.equals(value)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown interview status: " + value));
    }
}
