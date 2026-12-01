package com.talentforge.api.document;

/** A resume that passed {@link ResumeValidator}: cleaned file name, detected type, bytes and SHA-256 (hex). */
public record ValidatedResume(String fileName, ResumeType type, byte[] content, String sha256) {
}
