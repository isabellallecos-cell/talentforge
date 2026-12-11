-- Week 10: retention and deletion of applicant data.
--
--   retention_policies   one row per organization (defaults apply without one)
--   retention_runs       what each retention run (scheduled or manual) removed
--   applicant_erasures   one row per applicant erased on request
--
-- Retention only touches applications that ended in 'rejected' or 'withdrawn':
-- their resume is deleted resume_days after the stage change, the whole
-- application (interviews, scorecards, summaries, stage history) after
-- application_days, and an applicant left without applications goes with it.
-- Hired applications are kept; they leave TalentForge through the HR system.
--
-- The run and erasure tables hold IDs and counts only: no names, emails, file
-- names or notes, so the record of a deletion never brings the data back.
--
-- Rollback: forward-only. To undo, add a migration that drops
-- applicant_erasures, retention_runs, retention_policies and the two guard
-- functions. Deleted applicant data cannot be restored by a rollback.

CREATE TABLE retention_policies (
    organization_id   uuid         PRIMARY KEY REFERENCES organizations (id) ON DELETE CASCADE,
    application_days  integer      NOT NULL,
    resume_days       integer      NOT NULL,
    updated_by        uuid         NOT NULL REFERENCES app_users (id),
    updated_at        timestamptz  NOT NULL,
    version           bigint       NOT NULL DEFAULT 0,
    CONSTRAINT retention_policies_application_days_check CHECK (application_days BETWEEN 30 AND 1095),
    CONSTRAINT retention_policies_resume_days_check CHECK (resume_days BETWEEN 30 AND 1095),
    -- A resume never outlives the application it belongs to.
    CONSTRAINT retention_policies_resume_first CHECK (resume_days <= application_days)
);

CREATE TABLE retention_runs (
    id                     uuid         PRIMARY KEY,
    organization_id        uuid         NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    source                 varchar(16)  NOT NULL,
    requested_by           uuid         REFERENCES app_users (id),
    dry_run                boolean      NOT NULL,
    application_days       integer      NOT NULL,
    resume_days            integer      NOT NULL,
    applications_before    timestamptz  NOT NULL,
    resumes_before         timestamptz  NOT NULL,
    applications_deleted   integer      NOT NULL,
    resumes_deleted        integer      NOT NULL,
    applicants_deleted     integer      NOT NULL,
    -- More rows were due than one run removes; the next run continues.
    more_due               boolean      NOT NULL,
    started_at             timestamptz  NOT NULL,
    finished_at            timestamptz  NOT NULL,
    CONSTRAINT retention_runs_source_check CHECK (source IN ('scheduled', 'manual')),
    -- Scheduled runs have no requester; manual ones always do.
    CONSTRAINT retention_runs_requester_check CHECK ((source = 'manual') = (requested_by IS NOT NULL)),
    CONSTRAINT retention_runs_counts_check
        CHECK (applications_deleted >= 0 AND resumes_deleted >= 0 AND applicants_deleted >= 0),
    CONSTRAINT retention_runs_cutoffs_check CHECK (applications_before <= resumes_before),
    CONSTRAINT retention_runs_times_check CHECK (started_at <= finished_at)
);

CREATE INDEX retention_runs_org_started_idx ON retention_runs (organization_id, started_at DESC, id DESC);

-- Finds closed applications by age without scanning open ones.
CREATE INDEX applications_closed_stage_changed_idx ON applications (organization_id, stage_changed_at)
    WHERE stage IN ('rejected', 'withdrawn');

CREATE TABLE applicant_erasures (
    id                    uuid         PRIMARY KEY,
    organization_id       uuid         NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    -- The erased applicant's ID, kept so a repeated request is answered with
    -- this record. No foreign key: the applicant row is gone.
    applicant_id          uuid         NOT NULL,
    reason                varchar(32)  NOT NULL,
    erased_by             uuid         NOT NULL REFERENCES app_users (id),
    erased_at             timestamptz  NOT NULL,
    applications_deleted  integer      NOT NULL,
    resumes_deleted       integer      NOT NULL,
    interviews_deleted    integer      NOT NULL,
    scorecards_deleted    integer      NOT NULL,
    summaries_deleted     integer      NOT NULL,
    -- Model tokens of summaries made earlier the same UTC day, so erasing an
    -- applicant does not give the organization its daily summary budget back.
    summary_tokens_today  bigint       NOT NULL DEFAULT 0,
    CONSTRAINT applicant_erasures_applicant_key UNIQUE (organization_id, applicant_id),
    CONSTRAINT applicant_erasures_reason_check
        CHECK (reason IN ('applicant_request', 'duplicate', 'entered_in_error')),
    CONSTRAINT applicant_erasures_counts_check CHECK (
        applications_deleted >= 0 AND resumes_deleted >= 0 AND interviews_deleted >= 0
        AND scorecards_deleted >= 0 AND summaries_deleted >= 0 AND summary_tokens_today >= 0)
);

CREATE INDEX applicant_erasures_org_erased_idx ON applicant_erasures (organization_id, erased_at DESC);

-- Both logs are append-only. Deleting the organization still cascades
-- (pg_trigger_depth() > 1 inside the foreign-key trigger).
CREATE FUNCTION privacy_log_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' AND pg_trigger_depth() > 1 THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION '% is append-only', TG_TABLE_NAME USING ERRCODE = 'integrity_constraint_violation';
END;
$$;

CREATE TRIGGER retention_runs_append_only BEFORE UPDATE OR DELETE ON retention_runs
    FOR EACH ROW EXECUTE FUNCTION privacy_log_append_only();

CREATE TRIGGER applicant_erasures_append_only BEFORE UPDATE OR DELETE ON applicant_erasures
    FOR EACH ROW EXECUTE FUNCTION privacy_log_append_only();
