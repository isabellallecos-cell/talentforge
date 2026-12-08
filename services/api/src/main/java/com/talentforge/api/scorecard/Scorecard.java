package com.talentforge.api.scorecard;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** One interviewer's structured feedback on one interview. */
@Entity
@Table(name = "scorecards")
public class Scorecard {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "interview_id", nullable = false, updatable = false)
    private UUID interviewId;

    @Column(name = "author_id", nullable = false, updatable = false)
    private UUID authorId;

    @Column(nullable = false)
    private ScorecardStatus status;

    private Recommendation recommendation;

    private String summary;

    @Column(name = "submitted_at")
    private OffsetDateTime submittedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "scorecard_ratings", joinColumns = @JoinColumn(name = "scorecard_id"))
    private List<ScorecardRating> ratings = new ArrayList<>();

    @Version
    @Column(nullable = false)
    private Long version;

    protected Scorecard() {
    }

    public Scorecard(UUID organizationId, UUID interviewId, UUID authorId, OffsetDateTime now) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.interviewId = interviewId;
        this.authorId = authorId;
        this.status = ScorecardStatus.DRAFT;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /**
     * Replaces the draft's content; the caller has checked the status, version
     * and values. Saving the same content again changes nothing (no new
     * version), so repeated autosaves do not conflict with each other.
     */
    public void edit(Recommendation recommendation, String summary, Collection<ScorecardRating> ratings,
            OffsetDateTime now) {
        // Compare sorted copies (Hibernate's bag compares by identity); unchanged ratings are not rewritten.
        List<ScorecardRating> sorted = ratings.stream()
                .sorted(Comparator.comparing(ScorecardRating::getCriterion)).toList();
        boolean ratingsChanged = !getRatings().equals(sorted);
        if (!ratingsChanged && this.recommendation == recommendation && Objects.equals(this.summary, summary)) {
            return;
        }
        this.recommendation = recommendation;
        this.summary = summary;
        if (ratingsChanged) {
            this.ratings.clear();
            this.ratings.addAll(sorted);
        }
        this.updatedAt = now;
    }

    /** Makes the scorecard final; the caller has checked it is complete. */
    public void submit(OffsetDateTime now) {
        this.status = ScorecardStatus.SUBMITTED;
        this.submittedAt = now;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public UUID getInterviewId() {
        return interviewId;
    }

    public UUID getAuthorId() {
        return authorId;
    }

    public ScorecardStatus getStatus() {
        return status;
    }

    public Recommendation getRecommendation() {
        return recommendation;
    }

    public String getSummary() {
        return summary;
    }

    public OffsetDateTime getSubmittedAt() {
        return submittedAt;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    /** Ratings in criterion order. */
    public List<ScorecardRating> getRatings() {
        return ratings.stream().sorted(Comparator.comparing(ScorecardRating::getCriterion)).toList();
    }

    public Long getVersion() {
        return version;
    }
}
