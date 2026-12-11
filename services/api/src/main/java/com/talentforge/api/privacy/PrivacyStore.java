package com.talentforge.api.privacy;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL for retention and erasure. Every statement is scoped to one
 * organization. Rows are locked ({@code FOR UPDATE ... SKIP LOCKED}) before
 * they are deleted, and the delete repeats the retention condition, so an
 * application that someone moves back into the pipeline at the same moment
 * is never removed.
 */
@Repository
public class PrivacyStore {

    /** Stages whose applications retention may remove. Hired ones are kept. */
    static final String CLOSED_STAGES = "('rejected', 'withdrawn')";

    record PolicyRow(int applicationDays, int resumeDays, long version, UUID updatedBy, OffsetDateTime updatedAt) {
    }

    record RunRow(UUID id, UUID organizationId, String source, UUID requestedBy, boolean dryRun,
            int applicationDays, int resumeDays, OffsetDateTime applicationsBefore, OffsetDateTime resumesBefore,
            int applicationsDeleted, int resumesDeleted, int applicantsDeleted, boolean moreDue,
            OffsetDateTime startedAt, OffsetDateTime finishedAt) {
    }

    record ErasureRow(UUID id, UUID organizationId, UUID applicantId, String reason, UUID erasedBy,
            OffsetDateTime erasedAt, int applicationsDeleted, int resumesDeleted, int interviewsDeleted,
            int scorecardsDeleted, int summariesDeleted, long summaryTokensToday) {
    }

    /** What erasing one applicant removes, counted under the applicant's row lock. */
    record ErasureCounts(int applications, int resumes, int interviews, int scorecards, int summaries,
            long summaryTokensToday) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public PrivacyStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<UUID> organizationIds() {
        return jdbc.query("SELECT id FROM organizations ORDER BY id", new MapSqlParameterSource(),
                (rs, row) -> rs.getObject("id", UUID.class));
    }

    // ---- policy -------------------------------------------------------------------------------------------

    public Optional<PolicyRow> findPolicy(UUID organizationId) {
        return jdbc.query("""
                SELECT application_days, resume_days, version, updated_by, updated_at
                  FROM retention_policies WHERE organization_id = :org""", org(organizationId),
                (rs, row) -> new PolicyRow(rs.getInt("application_days"), rs.getInt("resume_days"),
                        rs.getLong("version"), rs.getObject("updated_by", UUID.class),
                        rs.getObject("updated_at", OffsetDateTime.class))).stream().findFirst();
    }

    /** Creates the organization's first policy; false if another request created one first. */
    public boolean insertPolicy(UUID organizationId, int applicationDays, int resumeDays, UUID userId,
            OffsetDateTime now) {
        return jdbc.update("""
                INSERT INTO retention_policies (organization_id, application_days, resume_days, updated_by, updated_at)
                VALUES (:org, :app, :resume, :user, :now)
                ON CONFLICT (organization_id) DO NOTHING""",
                org(organizationId).addValue("app", applicationDays).addValue("resume", resumeDays)
                        .addValue("user", userId).addValue("now", now)) == 1;
    }

    /** Changes the policy only if it is still at {@code expectedVersion}. */
    public boolean updatePolicy(UUID organizationId, int applicationDays, int resumeDays, long expectedVersion,
            UUID userId, OffsetDateTime now) {
        return jdbc.update("""
                UPDATE retention_policies
                   SET application_days = :app, resume_days = :resume, updated_by = :user, updated_at = :now,
                       version = version + 1
                 WHERE organization_id = :org AND version = :version""",
                org(organizationId).addValue("app", applicationDays).addValue("resume", resumeDays)
                        .addValue("user", userId).addValue("now", now).addValue("version", expectedVersion)) == 1;
    }

    // ---- retention ----------------------------------------------------------------------------------------

    /**
     * One retention run per organization at a time, across API instances. The
     * lock ends with the transaction.
     */
    public boolean tryLockRetention(UUID organizationId) {
        Boolean locked = jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(hashtextextended(:key, 0))",
                new MapSqlParameterSource("key", "talentforge:retention:" + organizationId), Boolean.class);
        return Boolean.TRUE.equals(locked);
    }

    /** Resumes of closed applications whose stage changed before {@code before}, locked. */
    public List<UUID> lockDueResumes(UUID organizationId, OffsetDateTime before, int limit) {
        return jdbc.query("""
                SELECT d.id
                  FROM application_documents d
                  JOIN applications a ON a.organization_id = d.organization_id AND a.id = d.application_id
                 WHERE d.organization_id = :org AND a.stage IN %s AND a.stage_changed_at < :before
                 ORDER BY a.stage_changed_at, d.id
                 LIMIT :limit
                 FOR UPDATE OF d, a SKIP LOCKED""".formatted(CLOSED_STAGES),
                org(organizationId).addValue("before", before).addValue("limit", limit),
                (rs, row) -> rs.getObject("id", UUID.class));
    }

    public int deleteResumes(UUID organizationId, List<UUID> ids, OffsetDateTime before) {
        if (ids.isEmpty()) {
            return 0;
        }
        return jdbc.update("""
                DELETE FROM application_documents d
                 USING applications a
                 WHERE d.organization_id = :org AND d.id = ANY(:ids)
                   AND a.organization_id = d.organization_id AND a.id = d.application_id
                   AND a.stage IN %s AND a.stage_changed_at < :before""".formatted(CLOSED_STAGES),
                org(organizationId).addValue("ids", ids.toArray(UUID[]::new)).addValue("before", before));
    }

    /** Closed applications whose stage changed before {@code before}, locked. */
    public List<UUID> lockDueApplications(UUID organizationId, OffsetDateTime before, int limit) {
        return jdbc.query("""
                SELECT a.id FROM applications a
                 WHERE a.organization_id = :org AND a.stage IN %s AND a.stage_changed_at < :before
                 ORDER BY a.stage_changed_at, a.id
                 LIMIT :limit
                 FOR UPDATE SKIP LOCKED""".formatted(CLOSED_STAGES),
                org(organizationId).addValue("before", before).addValue("limit", limit),
                (rs, row) -> rs.getObject("id", UUID.class));
    }

    /** Resumes that go with these applications (counted before the cascade removes them). */
    public int countResumesOf(UUID organizationId, List<UUID> applicationIds) {
        if (applicationIds.isEmpty()) {
            return 0;
        }
        Integer count = jdbc.queryForObject("""
                SELECT count(*) FROM application_documents
                 WHERE organization_id = :org AND application_id = ANY(:ids)""",
                org(organizationId).addValue("ids", applicationIds.toArray(UUID[]::new)), Integer.class);
        return count == null ? 0 : count;
    }

    /** Deletes the applications; interviews, scorecards, summaries, documents and history cascade. */
    public int deleteApplications(UUID organizationId, List<UUID> ids, OffsetDateTime before) {
        if (ids.isEmpty()) {
            return 0;
        }
        return jdbc.update("""
                DELETE FROM applications a
                 WHERE a.organization_id = :org AND a.id = ANY(:ids)
                   AND a.stage IN %s AND a.stage_changed_at < :before""".formatted(CLOSED_STAGES),
                org(organizationId).addValue("ids", ids.toArray(UUID[]::new)).addValue("before", before));
    }

    /** Applicants with no application left, locked. Ones in the middle of applying are skipped. */
    public List<UUID> lockApplicantsWithoutApplications(UUID organizationId, int limit) {
        return jdbc.query("""
                SELECT p.id FROM applicants p
                 WHERE p.organization_id = :org
                   AND NOT EXISTS (SELECT 1 FROM applications a
                                    WHERE a.organization_id = p.organization_id AND a.applicant_id = p.id)
                 ORDER BY p.created_at, p.id
                 LIMIT :limit
                 FOR UPDATE SKIP LOCKED""",
                org(organizationId).addValue("limit", limit), (rs, row) -> rs.getObject("id", UUID.class));
    }

    public int deleteApplicantsWithoutApplications(UUID organizationId, List<UUID> ids) {
        if (ids.isEmpty()) {
            return 0;
        }
        // A new statement sees applications committed since the rows were locked.
        return jdbc.update("""
                DELETE FROM applicants p
                 WHERE p.organization_id = :org AND p.id = ANY(:ids)
                   AND NOT EXISTS (SELECT 1 FROM applications a
                                    WHERE a.organization_id = p.organization_id AND a.applicant_id = p.id)""",
                org(organizationId).addValue("ids", ids.toArray(UUID[]::new)));
    }

    /** For a dry run: how many resumes are due, counting at most {@code cap}. */
    public int countDueResumes(UUID organizationId, OffsetDateTime before, int cap) {
        return capped("""
                SELECT 1 FROM application_documents d
                  JOIN applications a ON a.organization_id = d.organization_id AND a.id = d.application_id
                 WHERE d.organization_id = :org AND a.stage IN %s AND a.stage_changed_at < :before
                 LIMIT :cap""".formatted(CLOSED_STAGES), organizationId, before, cap);
    }

    /** For a dry run: how many applications are due, counting at most {@code cap}. */
    public int countDueApplications(UUID organizationId, OffsetDateTime before, int cap) {
        return capped("""
                SELECT 1 FROM applications a
                 WHERE a.organization_id = :org AND a.stage IN %s AND a.stage_changed_at < :before
                 LIMIT :cap""".formatted(CLOSED_STAGES), organizationId, before, cap);
    }

    /** For a dry run: applicants whose every application (if any) is due, counting at most {@code cap}. */
    public int countApplicantsLeftWithoutApplications(UUID organizationId, OffsetDateTime before, int cap) {
        return capped("""
                SELECT 1 FROM applicants p
                 WHERE p.organization_id = :org
                   AND NOT EXISTS (SELECT 1 FROM applications a
                                    WHERE a.organization_id = p.organization_id AND a.applicant_id = p.id
                                      AND NOT (a.stage IN %s AND a.stage_changed_at < :before))
                 LIMIT :cap""".formatted(CLOSED_STAGES), organizationId, before, cap);
    }

    public void insertRun(RunRow run) {
        jdbc.update("""
                INSERT INTO retention_runs (id, organization_id, source, requested_by, dry_run, application_days,
                    resume_days, applications_before, resumes_before, applications_deleted, resumes_deleted,
                    applicants_deleted, more_due, started_at, finished_at)
                VALUES (:id, :org, :source, :requestedBy, :dryRun, :applicationDays, :resumeDays,
                    :applicationsBefore, :resumesBefore, :applicationsDeleted, :resumesDeleted, :applicantsDeleted,
                    :moreDue, :startedAt, :finishedAt)""",
                org(run.organizationId()).addValue("id", run.id()).addValue("source", run.source())
                        .addValue("requestedBy", run.requestedBy()).addValue("dryRun", run.dryRun())
                        .addValue("applicationDays", run.applicationDays()).addValue("resumeDays", run.resumeDays())
                        .addValue("applicationsBefore", run.applicationsBefore())
                        .addValue("resumesBefore", run.resumesBefore())
                        .addValue("applicationsDeleted", run.applicationsDeleted())
                        .addValue("resumesDeleted", run.resumesDeleted())
                        .addValue("applicantsDeleted", run.applicantsDeleted()).addValue("moreDue", run.moreDue())
                        .addValue("startedAt", run.startedAt()).addValue("finishedAt", run.finishedAt()));
    }

    public List<RunRow> recentRuns(UUID organizationId, int limit) {
        return jdbc.query("""
                SELECT * FROM retention_runs WHERE organization_id = :org
                 ORDER BY started_at DESC, id DESC LIMIT :limit""",
                org(organizationId).addValue("limit", limit), PrivacyStore::runRow);
    }

    // ---- erasure ------------------------------------------------------------------------------------------

    /** Locks the applicant row; false if the organization has no such applicant. */
    public boolean lockApplicant(UUID organizationId, UUID applicantId) {
        return !jdbc.query("SELECT id FROM applicants WHERE organization_id = :org AND id = :id FOR UPDATE",
                org(organizationId).addValue("id", applicantId), (rs, row) -> rs.getObject("id", UUID.class))
                .isEmpty();
    }

    public ErasureCounts countForErasure(UUID organizationId, UUID applicantId, OffsetDateTime dayStart) {
        return jdbc.queryForObject("""
                WITH apps AS (
                    SELECT id FROM applications WHERE organization_id = :org AND applicant_id = :id
                ), ivs AS (
                    SELECT i.id FROM interviews i
                     WHERE i.organization_id = :org AND i.application_id IN (SELECT id FROM apps)
                )
                SELECT (SELECT count(*) FROM apps) AS applications,
                       (SELECT count(*) FROM application_documents
                         WHERE organization_id = :org AND application_id IN (SELECT id FROM apps)) AS resumes,
                       (SELECT count(*) FROM ivs) AS interviews,
                       (SELECT count(*) FROM scorecards
                         WHERE organization_id = :org AND interview_id IN (SELECT id FROM ivs)) AS scorecards,
                       (SELECT count(*) FROM candidate_summaries
                         WHERE organization_id = :org AND application_id IN (SELECT id FROM apps)) AS summaries,
                       (SELECT coalesce(sum(input_tokens + output_tokens), 0) FROM candidate_summaries
                         WHERE organization_id = :org AND application_id IN (SELECT id FROM apps)
                           AND created_at >= :dayStart) AS summary_tokens_today""",
                org(organizationId).addValue("id", applicantId).addValue("dayStart", dayStart),
                (rs, row) -> new ErasureCounts(rs.getInt("applications"), rs.getInt("resumes"),
                        rs.getInt("interviews"), rs.getInt("scorecards"), rs.getInt("summaries"),
                        rs.getLong("summary_tokens_today")));
    }

    /** Deletes the applicant; applications and everything under them cascade. */
    public int deleteApplicant(UUID organizationId, UUID applicantId) {
        return jdbc.update("DELETE FROM applicants WHERE organization_id = :org AND id = :id",
                org(organizationId).addValue("id", applicantId));
    }

    public void insertErasure(ErasureRow erasure) {
        jdbc.update("""
                INSERT INTO applicant_erasures (id, organization_id, applicant_id, reason, erased_by, erased_at,
                    applications_deleted, resumes_deleted, interviews_deleted, scorecards_deleted,
                    summaries_deleted, summary_tokens_today)
                VALUES (:id, :org, :applicant, :reason, :erasedBy, :erasedAt, :applications, :resumes,
                    :interviews, :scorecards, :summaries, :tokens)""",
                org(erasure.organizationId()).addValue("id", erasure.id())
                        .addValue("applicant", erasure.applicantId()).addValue("reason", erasure.reason())
                        .addValue("erasedBy", erasure.erasedBy()).addValue("erasedAt", erasure.erasedAt())
                        .addValue("applications", erasure.applicationsDeleted())
                        .addValue("resumes", erasure.resumesDeleted())
                        .addValue("interviews", erasure.interviewsDeleted())
                        .addValue("scorecards", erasure.scorecardsDeleted())
                        .addValue("summaries", erasure.summariesDeleted())
                        .addValue("tokens", erasure.summaryTokensToday()));
    }

    public Optional<ErasureRow> findErasure(UUID organizationId, UUID applicantId) {
        return jdbc.query("SELECT * FROM applicant_erasures WHERE organization_id = :org AND applicant_id = :id",
                org(organizationId).addValue("id", applicantId), PrivacyStore::erasureRow).stream().findFirst();
    }

    public List<ErasureRow> recentErasures(UUID organizationId, int limit) {
        return jdbc.query("""
                SELECT * FROM applicant_erasures WHERE organization_id = :org
                 ORDER BY erased_at DESC, id DESC LIMIT :limit""",
                org(organizationId).addValue("limit", limit), PrivacyStore::erasureRow);
    }

    // ---- helpers ------------------------------------------------------------------------------------------

    private int capped(String innerSql, UUID organizationId, OffsetDateTime before, int cap) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM (" + innerSql + ") due",
                org(organizationId).addValue("before", before).addValue("cap", cap), Integer.class);
        return count == null ? 0 : count;
    }

    private static MapSqlParameterSource org(UUID organizationId) {
        return new MapSqlParameterSource("org", organizationId);
    }

    private static RunRow runRow(ResultSet rs, int row) throws SQLException {
        return new RunRow(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
                rs.getString("source"), rs.getObject("requested_by", UUID.class), rs.getBoolean("dry_run"),
                rs.getInt("application_days"), rs.getInt("resume_days"),
                rs.getObject("applications_before", OffsetDateTime.class),
                rs.getObject("resumes_before", OffsetDateTime.class), rs.getInt("applications_deleted"),
                rs.getInt("resumes_deleted"), rs.getInt("applicants_deleted"), rs.getBoolean("more_due"),
                rs.getObject("started_at", OffsetDateTime.class), rs.getObject("finished_at", OffsetDateTime.class));
    }

    private static ErasureRow erasureRow(ResultSet rs, int row) throws SQLException {
        return new ErasureRow(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
                rs.getObject("applicant_id", UUID.class), rs.getString("reason"),
                rs.getObject("erased_by", UUID.class), rs.getObject("erased_at", OffsetDateTime.class),
                rs.getInt("applications_deleted"), rs.getInt("resumes_deleted"), rs.getInt("interviews_deleted"),
                rs.getInt("scorecards_deleted"), rs.getInt("summaries_deleted"), rs.getLong("summary_tokens_today"));
    }
}
