package com.talentforge.api.scorecard;

import java.util.Arrays;
import java.util.Optional;

/** The interviewer's overall call. There is no "unsure": an interviewer has to lean one way. */
public enum Recommendation {
    STRONG_NO("strong_no", "Strong no"),
    NO("no", "No"),
    YES("yes", "Yes"),
    STRONG_YES("strong_yes", "Strong yes");

    private final String key;
    private final String label;

    Recommendation(String key, String label) {
        this.key = key;
        this.label = label;
    }

    public String key() {
        return key;
    }

    public String label() {
        return label;
    }

    public static Optional<Recommendation> parse(String key) {
        return Arrays.stream(values()).filter(r -> r.key.equals(key)).findFirst();
    }
}
