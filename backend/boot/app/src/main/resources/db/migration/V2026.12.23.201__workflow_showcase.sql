-- What the owner shows on a workflow's card and detail page: a cover image from their library and one completed run
-- whose final output is the sample. Neither is copied by a fork, an export or a version. cover_asset_id has no
-- foreign key because the library belongs to another module; every read drops an asset that is no longer live.
-- Rollback: ALTER TABLE workflow DROP COLUMN cover_asset_id, DROP COLUMN sample_run_id.
ALTER TABLE workflow
    ADD COLUMN cover_asset_id uuid,
    ADD COLUMN sample_run_id  uuid REFERENCES workflow_run (id) ON DELETE SET NULL;

CREATE INDEX idx_workflow_sample_run ON workflow (sample_run_id) WHERE sample_run_id IS NOT NULL;
