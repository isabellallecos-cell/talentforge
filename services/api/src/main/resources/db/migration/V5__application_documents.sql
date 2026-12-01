-- Week 4: resumes uploaded with an application on the careers site.
--
--   applications --1:0..1--> application_documents (kind = 'resume')
--
-- The file is stored in PostgreSQL (bytea, at most 5 MiB) so the database
-- stays the single source of truth and deleting the row deletes the file.
-- The content type is the one the API detected from the bytes, never the
-- one the browser sent.
--
-- Rollback: Flyway migrations are forward-only here. To undo, add a new
-- migration that drops application_documents and the applications_org_id_key
-- constraint.

-- Lets child tables reference an application together with its organization.
ALTER TABLE applications ADD CONSTRAINT applications_org_id_key UNIQUE (organization_id, id);

CREATE TABLE application_documents (
    id               uuid          PRIMARY KEY,
    organization_id  uuid          NOT NULL REFERENCES organizations (id) ON DELETE CASCADE,
    application_id   uuid          NOT NULL,
    kind             varchar(16)   NOT NULL DEFAULT 'resume',
    file_name        varchar(255)  NOT NULL,
    content_type     varchar(100)  NOT NULL,
    size_bytes       integer       NOT NULL,
    sha256           varchar(64)   NOT NULL,
    content          bytea         NOT NULL,
    uploaded_at      timestamptz   NOT NULL,
    CONSTRAINT application_documents_org_id_key UNIQUE (organization_id, id),
    -- One resume per application.
    CONSTRAINT application_documents_application_kind_key UNIQUE (application_id, kind),
    CONSTRAINT application_documents_application_fk FOREIGN KEY (organization_id, application_id)
        REFERENCES applications (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT application_documents_kind_check CHECK (kind IN ('resume')),
    CONSTRAINT application_documents_content_type_check CHECK (content_type IN (
        'application/pdf',
        'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
        'text/plain; charset=utf-8')),
    CONSTRAINT application_documents_size_check
        CHECK (size_bytes BETWEEN 1 AND 5242880 AND octet_length(content) = size_bytes),
    CONSTRAINT application_documents_sha256_check CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT application_documents_file_name_not_blank CHECK (btrim(file_name) <> '')
);

CREATE INDEX application_documents_org_application_idx ON application_documents (organization_id, application_id);
