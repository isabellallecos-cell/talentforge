package com.talentforge.api.interview;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Serializes scheduling per interviewer and per candidate with PostgreSQL
 * transaction-scoped advisory locks, so two recruiters booking the same person
 * at the same moment cannot both pass the overlap check. Locks are released
 * at commit or rollback. Keys are taken in ascending order to avoid deadlocks.
 */
@Component
public class SchedulingLocks {

    private final JdbcTemplate jdbc;

    public SchedulingLocks(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Blocks until this transaction holds every interviewer's and the applicant's lock. */
    public void lock(UUID organizationId, Collection<UUID> interviewerIds, UUID applicantId) {
        TreeSet<Long> keys = new TreeSet<>();
        interviewerIds.forEach(id -> keys.add(key("interviewer", organizationId, id)));
        keys.add(key("applicant", organizationId, applicantId));
        for (long key : keys) {
            jdbc.query("SELECT pg_advisory_xact_lock(?)", rs -> { }, key);
        }
    }

    static long key(String kind, UUID organizationId, UUID id) {
        String name = "talentforge:schedule:" + kind + ":" + organizationId + ":" + id;
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)).getMostSignificantBits();
    }
}
