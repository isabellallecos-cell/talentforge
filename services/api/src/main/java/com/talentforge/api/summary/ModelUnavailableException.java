package com.talentforge.api.summary;

/** The summary model is switched off, unreachable or failed (503). */
public class ModelUnavailableException extends RuntimeException {

    public ModelUnavailableException(String message) {
        super(message);
    }
}
