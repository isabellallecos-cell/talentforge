package com.talentforge.api.document;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Document metadata for recruiters; the file itself is at {@code …/documents/{id}/content}. */
public record DocumentResponse(UUID id, String kind, String fileName, String contentType, int sizeBytes,
        String sha256, OffsetDateTime uploadedAt) {

    static DocumentResponse of(ApplicationDocumentRepository.Summary s) {
        return new DocumentResponse(s.getId(), s.getKind(), s.getFileName(), s.getContentType(), s.getSizeBytes(),
                s.getSha256(), s.getUploadedAt());
    }
}
