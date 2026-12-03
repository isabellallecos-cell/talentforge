package com.talentforge.api.interview;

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
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * One interview for one application. Times are instants; {@code timeZone} is
 * the IANA zone the interview was planned in and is used to show local times.
 */
@Entity
@Table(name = "interviews")
public class Interview {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private UUID applicationId;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false)
    private InterviewFormat format;

    private String location;

    @Column(name = "starts_at", nullable = false)
    private OffsetDateTime startsAt;

    @Column(name = "ends_at", nullable = false)
    private OffsetDateTime endsAt;

    @Column(name = "time_zone", nullable = false)
    private String timeZone;

    @Column(nullable = false)
    private InterviewStatus status;

    @Column(name = "cancel_reason")
    private String cancelReason;

    @Column(name = "cancelled_by")
    private UUID cancelledBy;

    @Column(name = "cancelled_at")
    private OffsetDateTime cancelledAt;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "interview_interviewers", joinColumns = @JoinColumn(name = "interview_id"))
    private Set<InterviewerRef> interviewers = new LinkedHashSet<>();

    @Version
    @Column(nullable = false)
    private Long version;

    protected Interview() {
    }

    public Interview(UUID organizationId, UUID applicationId, String title, InterviewFormat format, String location,
            OffsetDateTime startsAt, OffsetDateTime endsAt, String timeZone, Collection<UUID> interviewerIds,
            UUID createdBy, OffsetDateTime now) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.applicationId = applicationId;
        this.title = title;
        this.format = format;
        this.location = location;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.timeZone = timeZone;
        this.status = InterviewStatus.SCHEDULED;
        this.createdBy = createdBy;
        this.createdAt = now;
        this.updatedAt = now;
        interviewerIds.forEach(userId -> interviewers.add(new InterviewerRef(organizationId, userId)));
    }

    /** Cancels a scheduled interview; the caller has checked the status and version. */
    public void cancel(UUID actorId, String reason, OffsetDateTime now) {
        this.status = InterviewStatus.CANCELLED;
        this.cancelReason = reason;
        this.cancelledBy = actorId;
        this.cancelledAt = now;
        this.updatedAt = now;
    }

    public boolean isAssigned(UUID userId) {
        return interviewers.stream().anyMatch(ref -> ref.getUserId().equals(userId));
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

    public String getTitle() {
        return title;
    }

    public InterviewFormat getFormat() {
        return format;
    }

    public String getLocation() {
        return location;
    }

    public OffsetDateTime getStartsAt() {
        return startsAt;
    }

    public OffsetDateTime getEndsAt() {
        return endsAt;
    }

    public String getTimeZone() {
        return timeZone;
    }

    public InterviewStatus getStatus() {
        return status;
    }

    public String getCancelReason() {
        return cancelReason;
    }

    public UUID getCancelledBy() {
        return cancelledBy;
    }

    public OffsetDateTime getCancelledAt() {
        return cancelledAt;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public Set<InterviewerRef> getInterviewers() {
        return interviewers;
    }

    public Long getVersion() {
        return version;
    }
}
