package com.talentforge.api.application;

/** A stage move that conflicts with the application's current state (409). */
public class StageChangeException extends RuntimeException {

    private final String code;

    private StageChangeException(String code, String message) {
        super(message);
        this.code = code;
    }

    public static StageChangeException invalidTransition(ApplicationStage from, ApplicationStage to) {
        return new StageChangeException("invalid_transition", "Cannot move an application from "
                + from.dbValue() + " to " + to.dbValue() + ".");
    }

    public static StageChangeException staleVersion() {
        return new StageChangeException("stale_version",
                "Someone else changed this application. Reload it and try again.");
    }

    public String getCode() {
        return code;
    }
}
