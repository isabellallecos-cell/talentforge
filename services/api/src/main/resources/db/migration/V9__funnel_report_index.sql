-- Week 8: the funnel report picks applications by submission time across the
-- whole organization (optionally one posting). applications_org_posting_idx
-- only helps when the posting is known, so add an organization-wide index.
-- The report itself stores nothing: it is computed from applications and
-- stage_transitions on every request.
--
-- Rollback: DROP INDEX applications_org_submitted_idx;

CREATE INDEX applications_org_submitted_idx ON applications (organization_id, submitted_at);
