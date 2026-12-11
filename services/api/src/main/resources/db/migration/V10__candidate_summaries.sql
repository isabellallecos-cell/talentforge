-- Week 9: AI draft summaries with citations. A summary is generated from the
-- submitted scorecards of one application. The evidence the model saw is
-- stored with the draft (numbered items E1, E2, ...) and every summary point
-- cites at least one of them, so a reviewer can check each sentence against
-- what interviewers actually wrote. A draft is never a decision: it changes
-- no application, stage or scorecard.
--
-- Rollback: forward-only. To undo, add a migration that drops
-- candidate_summaries and candidate_summaries_guard().

CREATE TABLE candidate_summaries (
    id               uuid          PRIMARY KEY,
    organization_id  uuid          NOT NULL,
    application_id   uuid          NOT NULL,
    requested_by     uuid          NOT NULL REFERENCES app_users (id),
    status           varchar(16)   NOT NULL DEFAULT 'draft',
    model_name       varchar(64)   NOT NULL,
    model_version    varchar(64)   NOT NULL,
    prompt_version   varchar(64)   NOT NULL,
    -- SHA-256 (hex) of the evidence items in canonical form; same evidence + model + prompt = same draft.
    evidence_sha256  varchar(64)   NOT NULL,
    evidence         jsonb         NOT NULL,
    points           jsonb         NOT NULL,
    input_tokens     integer       NOT NULL,
    output_tokens    integer       NOT NULL,
    created_at       timestamptz   NOT NULL,
    CONSTRAINT candidate_summaries_application_fk FOREIGN KEY (organization_id, application_id)
        REFERENCES applications (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT candidate_summaries_evidence_key
        UNIQUE (application_id, evidence_sha256, model_name, model_version, prompt_version),
    -- Review decisions arrive with reviewer approval.
    CONSTRAINT candidate_summaries_status_check CHECK (status IN ('draft')),
    CONSTRAINT candidate_summaries_sha_check CHECK (evidence_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT candidate_summaries_evidence_check
        CHECK (jsonb_typeof(evidence) = 'array' AND jsonb_array_length(evidence) BETWEEN 1 AND 60),
    CONSTRAINT candidate_summaries_points_check
        CHECK (jsonb_typeof(points) = 'array' AND jsonb_array_length(points) BETWEEN 1 AND 12),
    CONSTRAINT candidate_summaries_tokens_check CHECK (input_tokens >= 0 AND output_tokens >= 0)
);

CREATE INDEX candidate_summaries_application_idx
    ON candidate_summaries (organization_id, application_id, created_at DESC);
-- Daily token budget per organization sums the day's drafts.
CREATE INDEX candidate_summaries_org_created_idx ON candidate_summaries (organization_id, created_at);

-- What the model produced and what it was shown never change after insert.
-- Deleting the application (retention) still removes its drafts.
CREATE FUNCTION candidate_summaries_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.id <> OLD.id OR NEW.organization_id <> OLD.organization_id
            OR NEW.application_id <> OLD.application_id OR NEW.requested_by <> OLD.requested_by
            OR NEW.model_name <> OLD.model_name OR NEW.model_version <> OLD.model_version
            OR NEW.prompt_version <> OLD.prompt_version OR NEW.evidence_sha256 <> OLD.evidence_sha256
            OR NEW.evidence <> OLD.evidence OR NEW.points <> OLD.points
            OR NEW.input_tokens <> OLD.input_tokens OR NEW.output_tokens <> OLD.output_tokens
            OR NEW.created_at <> OLD.created_at THEN
        RAISE EXCEPTION 'candidate summary % content cannot change', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER candidate_summaries_guard BEFORE UPDATE ON candidate_summaries
    FOR EACH ROW EXECUTE FUNCTION candidate_summaries_guard();
