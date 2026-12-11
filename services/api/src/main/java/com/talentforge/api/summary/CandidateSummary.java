package com.talentforge.api.summary;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A summary of one application's interview feedback, with the evidence it
 * cites. The model's content never changes; a reviewer approves it (possibly
 * with edited points) or rejects it once, and that decision is final.
 */
@Entity
@Table(name = "candidate_summaries")
public class CandidateSummary {

    public static final String DRAFT = "draft";
    public static final String APPROVED = "approved";
    public static final String REJECTED = "rejected";

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private UUID applicationId;

    @Column(name = "requested_by", nullable = false, updatable = false)
    private UUID requestedBy;

    @Column(nullable = false)
    private String status;

    @Column(name = "model_name", nullable = false, updatable = false)
    private String modelName;

    @Column(name = "model_version", nullable = false, updatable = false)
    private String modelVersion;

    @Column(name = "prompt_version", nullable = false, updatable = false)
    private String promptVersion;

    @Column(name = "evidence_sha256", nullable = false, updatable = false)
    private String evidenceSha256;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, updatable = false)
    private List<EvidenceItem> evidence;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, updatable = false)
    private List<SummaryPoint> points;

    @Column(name = "input_tokens", nullable = false, updatable = false)
    private int inputTokens;

    @Column(name = "output_tokens", nullable = false, updatable = false)
    private int outputTokens;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "reviewed_by")
    private UUID reviewedBy;

    @Column(name = "reviewed_at")
    private OffsetDateTime reviewedAt;

    @Column(name = "review_note")
    private String reviewNote;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "approved_points")
    private List<SummaryPoint> approvedPoints;

    protected CandidateSummary() {
    }

    public CandidateSummary(UUID organizationId, UUID applicationId, UUID requestedBy, String modelName,
            String modelVersion, String promptVersion, EvidencePack evidence, List<SummaryPoint> points,
            int inputTokens, int outputTokens, OffsetDateTime now) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.applicationId = applicationId;
        this.requestedBy = requestedBy;
        this.status = DRAFT;
        this.modelName = modelName;
        this.modelVersion = modelVersion;
        this.promptVersion = promptVersion;
        this.evidenceSha256 = evidence.sha256();
        this.evidence = evidence.items();
        this.points = List.copyOf(points);
        this.inputTokens = Math.max(0, inputTokens);
        this.outputTokens = Math.max(0, outputTokens);
        this.createdAt = now;
    }

    public boolean isDraft() {
        return DRAFT.equals(status);
    }

    /** Approves the draft with the given points (the model's own or a reviewer's edit). */
    public void approve(UUID reviewer, List<SummaryPoint> points, String note, OffsetDateTime now) {
        review(APPROVED, reviewer, note, now);
        this.approvedPoints = List.copyOf(points);
    }

    /** Rejects the draft; the reason is required. */
    public void reject(UUID reviewer, String note, OffsetDateTime now) {
        if (note == null || note.isBlank()) {
            throw new IllegalArgumentException("A rejection needs a note.");
        }
        review(REJECTED, reviewer, note, now);
    }

    private void review(String decision, UUID reviewer, String note, OffsetDateTime now) {
        if (!isDraft()) {
            throw new IllegalStateException("Summary " + id + " was already reviewed.");
        }
        if (reviewer.equals(requestedBy)) {
            throw new IllegalArgumentException("The requester cannot review their own summary.");
        }
        this.status = decision;
        this.reviewedBy = reviewer;
        this.reviewedAt = now;
        this.reviewNote = note;
    }

    /** True when the approved points differ from what the model wrote. */
    public boolean isEdited() {
        return approvedPoints != null && !approvedPoints.equals(points);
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

    public UUID getRequestedBy() {
        return requestedBy;
    }

    public String getStatus() {
        return status;
    }

    public String getModelName() {
        return modelName;
    }

    public String getModelVersion() {
        return modelVersion;
    }

    public String getPromptVersion() {
        return promptVersion;
    }

    public String getEvidenceSha256() {
        return evidenceSha256;
    }

    public List<EvidenceItem> getEvidence() {
        return evidence;
    }

    public List<SummaryPoint> getPoints() {
        return points;
    }

    public int getInputTokens() {
        return inputTokens;
    }

    public int getOutputTokens() {
        return outputTokens;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public UUID getReviewedBy() {
        return reviewedBy;
    }

    public OffsetDateTime getReviewedAt() {
        return reviewedAt;
    }

    public String getReviewNote() {
        return reviewNote;
    }

    public List<SummaryPoint> getApprovedPoints() {
        return approvedPoints;
    }
}
