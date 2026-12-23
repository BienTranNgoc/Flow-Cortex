-- A workflow deleted for good from the Trash. Its steps, versions, data store, reviews and links are deleted; the
-- row itself stays, marked, while runs, batches, schedule history, copies, reports or moderation history name it.
--
-- Additive: one nullable column, every existing row stays as it is.
-- Rollback: ALTER TABLE workflow DROP COLUMN purged_at (drops its check too).
ALTER TABLE workflow
    ADD COLUMN purged_at timestamptz,
    ADD CONSTRAINT ck_workflow_purged CHECK (purged_at IS NULL OR deleted_at IS NOT NULL);
