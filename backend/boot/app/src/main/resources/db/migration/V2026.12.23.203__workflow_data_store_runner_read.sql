-- The owner's mark that a run started by someone else may read a data-store entry. Until now the type 'template' was
-- that mark, so the existing templates keep it; every other entry stays the owner's alone.
--
-- Rollback (revert the code too). Run in one transaction, including the history delete:
--   BEGIN;
--   ALTER TABLE workflow_data_store DROP COLUMN readable_by_runners;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.23.203';
--   COMMIT;

ALTER TABLE workflow_data_store ADD COLUMN readable_by_runners boolean NOT NULL DEFAULT false;

UPDATE workflow_data_store SET readable_by_runners = true WHERE data_type = 'template';
