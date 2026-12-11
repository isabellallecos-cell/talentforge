package com.talentforge.api.privacy;

/**
 * New retention periods. {@code version} is the version last read: null while
 * the organization still uses the defaults.
 */
public record RetentionPolicyRequest(Integer applicationDays, Integer resumeDays, Long version) {
}
