package com.talentforge.api.scorecard;

import java.util.Arrays;

/** A draft is private to its author and editable; a submitted scorecard is final. */
public enum ScorecardStatus {
    DRAFT("draft"),
    SUBMITTED("submitted");

    private final String dbValue;

    ScorecardStatus(String dbValue) {
        this.dbValue = dbValue;
    }

    public String dbValue() {
        return dbValue;
    }

    public static ScorecardStatus fromDbValue(String value) {
        return Arrays.stream(values()).filter(s -> s.dbValue.equals(value)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown scorecard status: " + value));
    }
}
