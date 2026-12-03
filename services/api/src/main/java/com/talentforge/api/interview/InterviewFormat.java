package com.talentforge.api.interview;

import java.util.Arrays;
import java.util.Optional;

/** How the interview takes place. On-site interviews must name a location. */
public enum InterviewFormat {
    VIDEO("video"),
    PHONE("phone"),
    ONSITE("onsite");

    private final String dbValue;

    InterviewFormat(String dbValue) {
        this.dbValue = dbValue;
    }

    public String dbValue() {
        return dbValue;
    }

    public static Optional<InterviewFormat> parse(String value) {
        return Arrays.stream(values()).filter(f -> f.dbValue.equals(value)).findFirst();
    }

    public static InterviewFormat fromDbValue(String value) {
        return parse(value).orElseThrow(() -> new IllegalArgumentException("Unknown interview format: " + value));
    }
}
