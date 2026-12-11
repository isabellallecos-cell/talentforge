package com.talentforge.api.privacy;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * The organization's retention periods. {@code isDefault} is true (and
 * {@code version}, {@code updatedBy}, {@code updatedAt} null) until an admin
 * saves a policy.
 */
public record RetentionPolicyResponse(int applicationDays, int resumeDays, boolean isDefault, Long version,
        UUID updatedBy, OffsetDateTime updatedAt) {
}
