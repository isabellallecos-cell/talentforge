package com.talentforge.api.interview;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.util.Objects;
import java.util.UUID;

/**
 * One assigned interviewer. The organization is stored with the user so the
 * database can check that the interviewer is a member of the interview's
 * organization.
 */
@Embeddable
public class InterviewerRef {

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    protected InterviewerRef() {
    }

    public InterviewerRef(UUID organizationId, UUID userId) {
        this.organizationId = organizationId;
        this.userId = userId;
    }

    public UUID getUserId() {
        return userId;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof InterviewerRef ref && Objects.equals(organizationId, ref.organizationId)
                && Objects.equals(userId, ref.userId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(organizationId, userId);
    }
}
