-- Week 7: structured scorecards. Every assigned interviewer writes one
-- scorecard per interview: a rating from 1 to 4 for each fixed criterion, an
-- overall recommendation and a written summary. Drafts can be edited by their
-- author; a submitted scorecard is final.
--
-- Rollback: forward-only. To undo, add a migration that drops
-- scorecard_ratings, scorecards (in that order) and the two guard functions.

CREATE TABLE scorecards (
    id               uuid          PRIMARY KEY,
    organization_id  uuid          NOT NULL,
    interview_id     uuid          NOT NULL,
    author_id        uuid          NOT NULL,
    status           varchar(16)   NOT NULL DEFAULT 'draft',
    recommendation   varchar(16),
    summary          varchar(4000),
    submitted_at     timestamptz,
    created_at       timestamptz   NOT NULL,
    updated_at       timestamptz   NOT NULL,
    version          bigint        NOT NULL DEFAULT 0,
    -- One scorecard per interviewer and interview.
    CONSTRAINT scorecards_author_key UNIQUE (interview_id, author_id),
    CONSTRAINT scorecards_interview_fk FOREIGN KEY (organization_id, interview_id)
        REFERENCES interviews (organization_id, id) ON DELETE CASCADE,
    -- Only people assigned to the interview write its scorecards.
    CONSTRAINT scorecards_author_fk FOREIGN KEY (interview_id, author_id)
        REFERENCES interview_interviewers (interview_id, user_id),
    CONSTRAINT scorecards_status_check CHECK (status IN ('draft', 'submitted')),
    CONSTRAINT scorecards_recommendation_check
        CHECK (recommendation IS NULL OR recommendation IN ('strong_no', 'no', 'yes', 'strong_yes')),
    -- A submitted scorecard has a recommendation, a summary and a submission time; a draft has no time.
    CONSTRAINT scorecards_submission_check CHECK (
        (status = 'draft' AND submitted_at IS NULL)
        OR (status = 'submitted' AND submitted_at IS NOT NULL AND recommendation IS NOT NULL
            AND summary IS NOT NULL AND btrim(summary) <> ''))
);

CREATE INDEX scorecards_interview_idx ON scorecards (organization_id, interview_id);

CREATE TABLE scorecard_ratings (
    scorecard_id  uuid           NOT NULL REFERENCES scorecards (id) ON DELETE CASCADE,
    criterion     varchar(32)    NOT NULL,
    rating        integer        NOT NULL,
    notes         varchar(2000),
    PRIMARY KEY (scorecard_id, criterion),
    CONSTRAINT scorecard_ratings_criterion_check
        CHECK (criterion IN ('role_skills', 'problem_solving', 'communication', 'collaboration')),
    -- 1 does not meet, 2 partly meets, 3 meets, 4 exceeds. No neutral middle.
    CONSTRAINT scorecard_ratings_rating_check CHECK (rating BETWEEN 1 AND 4),
    CONSTRAINT scorecard_ratings_notes_not_blank CHECK (notes IS NULL OR btrim(notes) <> '')
);

-- A submitted scorecard never changes: no field updates, no move back to
-- draft, and its ratings cannot be added, changed or removed. Deleting the
-- interview (and with it the scorecard) is still possible for retention.
CREATE FUNCTION scorecards_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status = 'submitted' THEN
        RAISE EXCEPTION 'scorecard % is submitted and cannot change', OLD.id
            USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.id <> OLD.id OR NEW.organization_id <> OLD.organization_id
            OR NEW.interview_id <> OLD.interview_id OR NEW.author_id <> OLD.author_id
            OR NEW.created_at <> OLD.created_at THEN
        RAISE EXCEPTION 'scorecard % identity cannot change', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER scorecards_guard BEFORE UPDATE ON scorecards
    FOR EACH ROW EXECUTE FUNCTION scorecards_guard();

CREATE FUNCTION scorecard_ratings_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    target uuid;
BEGIN
    IF TG_OP = 'DELETE' THEN
        target := OLD.scorecard_id;
    ELSE
        target := NEW.scorecard_id;
    END IF;
    IF EXISTS (SELECT 1 FROM scorecards WHERE id = target AND status = 'submitted') THEN
        RAISE EXCEPTION 'ratings of submitted scorecard % cannot change', target
            USING ERRCODE = 'check_violation';
    END IF;
    IF TG_OP = 'UPDATE' AND NEW.scorecard_id <> OLD.scorecard_id THEN
        RAISE EXCEPTION 'a rating cannot move to another scorecard' USING ERRCODE = 'check_violation';
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER scorecard_ratings_guard BEFORE INSERT OR UPDATE OR DELETE ON scorecard_ratings
    FOR EACH ROW EXECUTE FUNCTION scorecard_ratings_guard();
