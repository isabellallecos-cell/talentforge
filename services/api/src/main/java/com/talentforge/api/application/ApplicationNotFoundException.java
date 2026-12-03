package com.talentforge.api.application;

/** Unknown application, or one that belongs to another organization (same answer for both). */
public class ApplicationNotFoundException extends RuntimeException {

    public ApplicationNotFoundException() {
        super("Application not found");
    }
}
