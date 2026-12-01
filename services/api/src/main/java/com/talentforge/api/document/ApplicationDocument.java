package com.talentforge.api.document;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * A file attached to an application; today only the applicant's resume. Rows
 * are immutable: a recruiter can delete one but not change it. Listing uses
 * {@link ApplicationDocumentRepository.Summary} so the bytes are only loaded
 * for a download.
 */
@Entity
@Table(name = "application_documents")
public class ApplicationDocument {

    public static final String KIND_RESUME = "resume";

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private UUID applicationId;

    @Column(nullable = false, updatable = false)
    private String kind;

    @Column(name = "file_name", nullable = false, updatable = false)
    private String fileName;

    @Column(name = "content_type", nullable = false, updatable = false)
    private String contentType;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private int sizeBytes;

    @Column(nullable = false, updatable = false)
    private String sha256;

    @Column(nullable = false, updatable = false)
    private byte[] content;

    @Column(name = "uploaded_at", nullable = false, updatable = false)
    private OffsetDateTime uploadedAt;

    protected ApplicationDocument() {
    }

    public static ApplicationDocument resume(UUID id, UUID organizationId, UUID applicationId,
            ValidatedResume resume, OffsetDateTime uploadedAt) {
        ApplicationDocument document = new ApplicationDocument();
        document.id = id;
        document.organizationId = organizationId;
        document.applicationId = applicationId;
        document.kind = KIND_RESUME;
        document.fileName = resume.fileName();
        document.contentType = resume.type().contentType();
        document.sizeBytes = resume.content().length;
        document.sha256 = resume.sha256();
        document.content = resume.content();
        document.uploadedAt = uploadedAt;
        return document;
    }

    public UUID getId() {
        return id;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public UUID getApplicationId() {
        return applicationId;
    }

    public String getKind() {
        return kind;
    }

    public String getFileName() {
        return fileName;
    }

    public String getContentType() {
        return contentType;
    }

    public int getSizeBytes() {
        return sizeBytes;
    }

    public String getSha256() {
        return sha256;
    }

    public byte[] getContent() {
        return content;
    }

    public OffsetDateTime getUploadedAt() {
        return uploadedAt;
    }
}
