-- Film studio: films above a limit of all films take turns, and a press on a failed try is stored as a wish.
--
-- Rollback (revert the code too):
--   BEGIN;
--   ALTER TABLE film DROP COLUMN turn_since, DROP COLUMN turn_asked_at;
--   ALTER TABLE film_take DROP COLUMN again;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.28.100';
--   COMMIT;

ALTER TABLE film
    ADD COLUMN turn_since    TIMESTAMPTZ,
    ADD COLUMN turn_asked_at TIMESTAMPTZ;

ALTER TABLE film_take
    ADD COLUMN again BOOLEAN NOT NULL DEFAULT FALSE;
