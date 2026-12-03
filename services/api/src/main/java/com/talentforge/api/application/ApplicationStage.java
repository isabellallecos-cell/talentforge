package com.talentforge.api.application;

import java.util.Arrays;
import java.util.Optional;

/** Where an application is in the hiring pipeline. {@link ApplicationPipeline} holds the allowed moves. */
public enum ApplicationStage {
    SUBMITTED("submitted"),
    SCREENING("screening"),
    INTERVIEW("interview"),
    OFFER("offer"),
    HIRED("hired"),
    REJECTED("rejected"),
    WITHDRAWN("withdrawn");

    private final String dbValue;

    ApplicationStage(String dbValue) {
        this.dbValue = dbValue;
    }

    /** Value stored in the database and returned by the API. */
    public String dbValue() {
        return dbValue;
    }

    /** Hired, rejected and withdrawn applications are no longer in progress. */
    public boolean isClosed() {
        return this == HIRED || this == REJECTED || this == WITHDRAWN;
    }

    public static Optional<ApplicationStage> parse(String value) {
        return Arrays.stream(values()).filter(stage -> stage.dbValue.equals(value)).findFirst();
    }

    public static ApplicationStage fromDbValue(String value) {
        return parse(value).orElseThrow(() -> new IllegalArgumentException("Unknown application stage: " + value));
    }
}
