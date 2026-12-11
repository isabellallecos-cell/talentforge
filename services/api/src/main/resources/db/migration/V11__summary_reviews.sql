-- Week 10: reviewer approval of AI summary drafts. A draft is not usable until
-- a reviewer (summaries:review) who did not request it approves it, possibly
-- with edited points, or rejects it with a reason. The decision is made once
-- and is final. The model's points and the evidence stay unchanged next to
-- the approved text, so the difference is always visible.
--
-- Rollback: forward-only. To undo, add a migration that deletes reviewed rows
-- or sets them back to draft with the guard trigger disabled, drops the new
-- columns and restores the V10 status CHECK and guard function.

ALTER TABLE candidate_summaries
    ADD COLUMN reviewed_by     uuid        REFERENCES app_users (id),
    ADD COLUMN reviewed_at     timestamptz,
    ADD COLUMN review_note     text,
    ADD COLUMN approved_points jsonb;

ALTER TABLE candidate_summaries DROP CONSTRAINT candidate_summaries_status_check;
ALTER TABLE candidate_summaries
    ADD CONSTRAINT candidate_summaries_status_check CHECK (status IN ('draft', 'approved', 'rejected')),
    -- Each status has exactly the review fields it needs.
    ADD CONSTRAINT candidate_summaries_review_check CHECK (
        (status = 'draft' AND reviewed_by IS NULL AND reviewed_at IS NULL AND review_note IS NULL
            AND approved_points IS NULL)
        OR (status = 'approved' AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL
            AND approved_points IS NOT NULL)
        OR (status = 'rejected' AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL
            AND review_note IS NOT NULL AND btrim(review_note) <> '' AND approved_points IS NULL)),
    -- Four eyes: whoever asked for the draft cannot approve or reject it.
    ADD CONSTRAINT candidate_summaries_reviewer_check CHECK (reviewed_by IS NULL OR reviewed_by <> requested_by),
    ADD CONSTRAINT candidate_summaries_review_note_check
        CHECK (review_note IS NULL OR char_length(review_note) <= 1000),
    ADD CONSTRAINT candidate_summaries_approved_points_check CHECK (approved_points IS NULL
        OR (jsonb_typeof(approved_points) = 'array' AND jsonb_array_length(approved_points) BETWEEN 1 AND 12)),
    ADD CONSTRAINT candidate_summaries_reviewed_at_check CHECK (reviewed_at IS NULL OR reviewed_at >= created_at);

-- Lists of drafts waiting for review per organization.
CREATE INDEX candidate_summaries_org_status_idx ON candidate_summaries (organization_id, status, created_at);

-- Content never changes (as in V10); the review fields are written once, when
-- a draft becomes approved or rejected, and never again.
CREATE OR REPLACE FUNCTION candidate_summaries_guard() RETURNS trigger LANGUAGE plpgsql AS $$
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
    IF OLD.status <> 'draft' AND (NEW.status IS DISTINCT FROM OLD.status
            OR NEW.reviewed_by IS DISTINCT FROM OLD.reviewed_by
            OR NEW.reviewed_at IS DISTINCT FROM OLD.reviewed_at
            OR NEW.review_note IS DISTINCT FROM OLD.review_note
            OR NEW.approved_points IS DISTINCT FROM OLD.approved_points) THEN
        RAISE EXCEPTION 'candidate summary % was already reviewed', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;
