package com.talentforge.api.application;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One stage move of an application: who, from where to where, why, and the
 * application version it produced. Append-only (a database trigger rejects
 * UPDATE and direct DELETE).
 */
@Entity
@Table(name = "stage_transitions")
public class StageTransition {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private UUID applicationId;

    @Column(name = "actor_id", nullable = false, updatable = false)
    private UUID actorId;

    @Column(name = "from_stage", nullable = false, updatable = false)
    private ApplicationStage fromStage;

    @Column(name = "to_stage", nullable = false, updatable = false)
    private ApplicationStage toStage;

    @Column(updatable = false)
    private String reason;

    @Column(nullable = false, updatable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected StageTransition() {
    }

    /** Records the move that left {@code application} in its current stage and version. */
    public StageTransition(Application application, UUID actorId, ApplicationStage fromStage, String reason,
            OffsetDateTime now) {
        this.id = UUID.randomUUID();
        this.organizationId = application.getOrganizationId();
        this.applicationId = application.getId();
        this.actorId = actorId;
        this.fromStage = fromStage;
        this.toStage = application.getStage();
        this.reason = reason;
        this.version = application.getVersion();
        this.createdAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getApplicationId() {
        return applicationId;
    }

    public UUID getActorId() {
        return actorId;
    }

    public ApplicationStage getFromStage() {
        return fromStage;
    }

    public ApplicationStage getToStage() {
        return toStage;
    }

    public String getReason() {
        return reason;
    }

    public long getVersion() {
        return version;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
