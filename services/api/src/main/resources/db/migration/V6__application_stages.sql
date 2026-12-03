-- Week 5: applications move through hiring stages.
--
--   submitted -> screening -> interview -> offer -> hired
--   any active stage -> rejected | withdrawn
--   interview -> screening, offer -> interview      (step back, reason required)
--   rejected -> screening                            (reconsider, reason required)
--
-- The allowed moves live in ApplicationPipeline; the database keeps the stage
-- values valid and the history append-only. Every move records who made it,
-- why, and the application version it produced.
--
-- Rollback: forward-only. To undo, add a migration that drops
-- stage_transitions and its trigger function, renames applications.stage back
-- to status, drops stage_changed_at and restores the status CHECK (only once no
-- application has left 'submitted').

ALTER TABLE applications RENAME COLUMN status TO stage;
ALTER TABLE applications DROP CONSTRAINT applications_status_check;
ALTER TABLE applications ADD CONSTRAINT applications_stage_check
    CHECK (stage IN ('submitted', 'screening', 'interview', 'offer', 'hired', 'rejected', 'withdrawn'));

ALTER TABLE applications ADD COLUMN stage_changed_at timestamptz;
UPDATE applications SET stage_changed_at = submitted_at;
ALTER TABLE applications ALTER COLUMN stage_changed_at SET NOT NULL;

CREATE INDEX applications_org_posting_stage_idx ON applications (organization_id, job_posting_id, stage);

CREATE TABLE stage_transitions (
    id               uuid          PRIMARY KEY,
    organization_id  uuid          NOT NULL,
    application_id   uuid          NOT NULL,
    actor_id         uuid          NOT NULL REFERENCES app_users (id),
    from_stage       varchar(32)   NOT NULL,
    to_stage         varchar(32)   NOT NULL,
    reason           varchar(2000),
    -- The application's version after this move.
    version          bigint        NOT NULL,
    created_at       timestamptz   NOT NULL,
    CONSTRAINT stage_transitions_application_fk FOREIGN KEY (organization_id, application_id)
        REFERENCES applications (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT stage_transitions_from_stage_check
        CHECK (from_stage IN ('submitted', 'screening', 'interview', 'offer', 'hired', 'rejected', 'withdrawn')),
    CONSTRAINT stage_transitions_to_stage_check
        CHECK (to_stage IN ('submitted', 'screening', 'interview', 'offer', 'hired', 'rejected', 'withdrawn')),
    CONSTRAINT stage_transitions_moves_check CHECK (from_stage <> to_stage),
    CONSTRAINT stage_transitions_reason_not_blank CHECK (reason IS NULL OR btrim(reason) <> ''),
    -- Rejecting or withdrawing always says why.
    CONSTRAINT stage_transitions_reason_required
        CHECK (to_stage NOT IN ('rejected', 'withdrawn') OR reason IS NOT NULL),
    -- One entry per version: two concurrent moves cannot both be recorded.
    CONSTRAINT stage_transitions_application_version_key UNIQUE (application_id, version)
);

CREATE INDEX stage_transitions_application_idx ON stage_transitions (organization_id, application_id, created_at);

-- Same rule as requisition_events: UPDATE is always rejected, DELETE only when
-- it cascades from the application or organization.
CREATE FUNCTION stage_transitions_append_only() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' AND pg_trigger_depth() > 1 THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION 'stage_transitions is append-only'
        USING ERRCODE = 'integrity_constraint_violation';
END;
$$;

CREATE TRIGGER stage_transitions_append_only
    BEFORE UPDATE OR DELETE ON stage_transitions
    FOR EACH ROW EXECUTE FUNCTION stage_transitions_append_only();
