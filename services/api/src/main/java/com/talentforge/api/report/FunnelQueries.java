package com.talentforge.api.report;

import com.talentforge.api.application.ApplicationStage;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Reads the rows the funnel report is computed from. Both queries pick the
 * same cohort: applications of one organization (optionally one posting)
 * submitted in {@code [from, to)}. Nothing about the applicant is read.
 */
@Repository
public class FunnelQueries {

    /** One application of the cohort. {@code leftStage} is set only for rejected and withdrawn ones. */
    public record CohortApplication(UUID id, OffsetDateTime submittedAt, ApplicationStage stage,
            ApplicationStage leftStage) {
    }

    /** The first time an application of the cohort moved into {@code stage}. */
    public record FirstReach(UUID applicationId, ApplicationStage stage, OffsetDateTime at) {
    }

    private static final String COHORT = """
            a.organization_id = :org AND a.submitted_at >= :from AND a.submitted_at < :to""";

    private final NamedParameterJdbcTemplate jdbc;

    public FunnelQueries(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** At most {@code limit} applications, oldest submission first. */
    public List<CohortApplication> cohort(UUID organizationId, UUID postingId, OffsetDateTime from,
            OffsetDateTime to, int limit) {
        String sql = """
                SELECT a.id, a.submitted_at, a.stage,
                       CASE WHEN a.stage IN ('rejected', 'withdrawn') THEN (
                           SELECT t.from_stage FROM stage_transitions t
                            WHERE t.organization_id = a.organization_id AND t.application_id = a.id
                            ORDER BY t.version DESC LIMIT 1) END AS left_stage
                  FROM applications a
                 WHERE %s%s
                 ORDER BY a.submitted_at, a.id
                 LIMIT :limit""".formatted(COHORT, postingFilter(postingId));
        return jdbc.query(sql, params(organizationId, postingId, from, to).addValue("limit", limit),
                (rs, row) -> {
                    String left = rs.getString("left_stage");
                    return new CohortApplication(rs.getObject("id", UUID.class),
                            rs.getObject("submitted_at", OffsetDateTime.class),
                            ApplicationStage.fromDbValue(rs.getString("stage")),
                            left == null ? null : ApplicationStage.fromDbValue(left));
                });
    }

    /** For every application of the cohort, the first move into each stage it ever entered. */
    public List<FirstReach> firstReaches(UUID organizationId, UUID postingId, OffsetDateTime from,
            OffsetDateTime to) {
        String sql = """
                SELECT t.application_id, t.to_stage, min(t.created_at) AS first_at
                  FROM stage_transitions t
                  JOIN applications a ON a.organization_id = t.organization_id AND a.id = t.application_id
                 WHERE t.organization_id = :org AND %s%s
                 GROUP BY t.application_id, t.to_stage""".formatted(COHORT, postingFilter(postingId));
        return jdbc.query(sql, params(organizationId, postingId, from, to),
                (rs, row) -> new FirstReach(rs.getObject("application_id", UUID.class),
                        ApplicationStage.fromDbValue(rs.getString("to_stage")),
                        rs.getObject("first_at", OffsetDateTime.class)));
    }

    private static String postingFilter(UUID postingId) {
        return postingId == null ? "" : " AND a.job_posting_id = :posting";
    }

    private static MapSqlParameterSource params(UUID organizationId, UUID postingId, OffsetDateTime from,
            OffsetDateTime to) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("org", organizationId)
                .addValue("from", from)
                .addValue("to", to);
        if (postingId != null) {
            params.addValue("posting", postingId);
        }
        return params;
    }
}
