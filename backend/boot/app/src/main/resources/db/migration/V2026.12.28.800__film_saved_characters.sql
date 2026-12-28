-- Film studio: the name and description of a saved character, as they were when the film was started.
--
-- Rollback (revert the code too):
--   BEGIN;
--   ALTER TABLE film_reference DROP COLUMN name, DROP COLUMN description;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.28.800';
--   COMMIT;

-- Both are null for a picture the member uploaded.
ALTER TABLE film_reference
    ADD COLUMN name        TEXT,
    ADD COLUMN description TEXT;
