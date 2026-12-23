-- A run retry carries earlier steps over as copies, while the runs those steps started stay tied to the original step.
-- The copy now names the step it was copied from, so what it read can still be found. NULL for a step that ran itself.
--
-- Metadata only: the foreign key is NOT VALID, so no row is scanned while the table lock is held.
--
-- Rollback (revert the code too). Run in one transaction, including the history delete:
--   BEGIN;
--   ALTER TABLE run_step DROP COLUMN reused_from_step_id;
--   DELETE FROM flyway_schema_history WHERE version IN ('2026.12.23.205', '2026.12.23.206');
--   COMMIT;

SET LOCAL lock_timeout = '10s';

ALTER TABLE run_step
    ADD COLUMN reused_from_step_id uuid,
    ADD CONSTRAINT run_step_reused_from_fk FOREIGN KEY (reused_from_step_id) REFERENCES run_step (id) NOT VALID;
