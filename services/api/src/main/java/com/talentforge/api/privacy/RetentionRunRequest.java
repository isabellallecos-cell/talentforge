package com.talentforge.api.privacy;

/** {@code dryRun: true} counts what is due without deleting anything. */
public record RetentionRunRequest(Boolean dryRun) {
}
