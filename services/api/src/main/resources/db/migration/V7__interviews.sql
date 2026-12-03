-- Week 6: recruiters schedule interviews for an application and assign
-- interviewers from the same organization.
--
-- Times are stored as instants (timestamptz) together with the IANA time zone
-- the interview was planned in, so the local wall-clock time shown to people
-- is derived from the zone rules instead of a fixed offset. Overlap checks
-- between interviews arrive with conflict detection.
--
-- Rollback: forward-only. To undo, add a migration that drops
-- interview_interviewers and interviews (in that order) and the
-- interviews_org_id_key it depends on.

CREATE TABLE interviews (
    id                uuid          PRIMARY KEY,
    organization_id   uuid          NOT NULL,
    application_id    uuid          NOT NULL,
    title             varchar(120)  NOT NULL,
    format            varchar(16)   NOT NULL,
    location          varchar(300),
    starts_at         timestamptz   NOT NULL,
    ends_at           timestamptz   NOT NULL,
    time_zone         varchar(64)   NOT NULL,
    status            varchar(16)   NOT NULL DEFAULT 'scheduled',
    cancel_reason     varchar(2000),
    cancelled_by      uuid          REFERENCES app_users (id),
    cancelled_at      timestamptz,
    created_by        uuid          NOT NULL REFERENCES app_users (id),
    created_at        timestamptz   NOT NULL,
    updated_at        timestamptz   NOT NULL,
    version           bigint        NOT NULL DEFAULT 0,
    CONSTRAINT interviews_org_id_key UNIQUE (organization_id, id),
    CONSTRAINT interviews_application_fk FOREIGN KEY (organization_id, application_id)
        REFERENCES applications (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT interviews_title_not_blank CHECK (btrim(title) <> ''),
    CONSTRAINT interviews_format_check CHECK (format IN ('video', 'phone', 'onsite')),
    CONSTRAINT interviews_location_not_blank CHECK (location IS NULL OR btrim(location) <> ''),
    -- An on-site interview always says where.
    CONSTRAINT interviews_onsite_location CHECK (format <> 'onsite' OR location IS NOT NULL),
    -- 15 minutes to 8 hours.
    CONSTRAINT interviews_duration_check
        CHECK (ends_at >= starts_at + interval '15 minutes' AND ends_at <= starts_at + interval '8 hours'),
    CONSTRAINT interviews_time_zone_not_blank CHECK (btrim(time_zone) <> ''),
    CONSTRAINT interviews_status_check CHECK (status IN ('scheduled', 'cancelled')),
    -- Cancelling records who, when and why; a scheduled interview has none of these.
    CONSTRAINT interviews_cancellation_check CHECK (
        (status = 'scheduled' AND cancel_reason IS NULL AND cancelled_by IS NULL AND cancelled_at IS NULL)
        OR (status = 'cancelled' AND btrim(cancel_reason) <> '' AND cancelled_by IS NOT NULL
            AND cancelled_at IS NOT NULL))
);

CREATE INDEX interviews_application_idx ON interviews (organization_id, application_id, starts_at);

CREATE TABLE interview_interviewers (
    interview_id     uuid NOT NULL,
    organization_id  uuid NOT NULL,
    user_id          uuid NOT NULL,
    PRIMARY KEY (interview_id, user_id),
    CONSTRAINT interview_interviewers_interview_fk FOREIGN KEY (organization_id, interview_id)
        REFERENCES interviews (organization_id, id) ON DELETE CASCADE,
    -- Interviewers are members of the interview's organization. Removing a
    -- member who still has interviews is refused until they are reassigned.
    CONSTRAINT interview_interviewers_member_fk FOREIGN KEY (organization_id, user_id)
        REFERENCES memberships (organization_id, user_id)
);

-- "My interviews": an interviewer's assignments within one organization.
CREATE INDEX interview_interviewers_user_idx ON interview_interviewers (organization_id, user_id);
