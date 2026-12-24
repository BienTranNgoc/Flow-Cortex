-- The editable copy of a member's CV for one check, and its saved versions. Holds personal data: deleting a row of
-- cv_document removes its versions. run_id has no foreign key, so deleting a run from the history keeps the CV.
-- Rollback: redeploy the previous image; it ignores both tables. To remove the data as well:
-- DROP TABLE cv_document_version; DROP TABLE cv_document;
CREATE TABLE cv_document (
    id          uuid         PRIMARY KEY,
    owner_id    uuid         NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    run_id      uuid         NOT NULL,
    title       varchar(200) NOT NULL,
    content     text         NOT NULL,
    suggestions text         NOT NULL,
    revision    integer      NOT NULL,
    created_at  timestamptz  NOT NULL,
    updated_at  timestamptz  NOT NULL,
    CONSTRAINT uq_cv_document_owner_run UNIQUE (owner_id, run_id)
);

CREATE TABLE cv_document_version (
    id          bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    document_id uuid         NOT NULL REFERENCES cv_document (id) ON DELETE CASCADE,
    revision    integer      NOT NULL,
    reason      varchar(32)  NOT NULL,
    content     text         NOT NULL,
    created_at  timestamptz  NOT NULL
);

CREATE INDEX idx_cv_document_version_document ON cv_document_version (document_id, id DESC);
