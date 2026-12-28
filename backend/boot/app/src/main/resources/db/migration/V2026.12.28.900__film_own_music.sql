-- Film studio: the member's own music, as the film's own copy in the store.
--
-- Rollback (revert the code too). It forgets the copies, which then stay in the store: purge films with own_music first.
--   BEGIN;
--   ALTER TABLE film DROP COLUMN own_music, DROP COLUMN own_music_gone;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.28.900';
--   COMMIT;

-- The id is also the name of the copy. It stays when the file is gone, which the second column tells.
ALTER TABLE film
    ADD COLUMN own_music      UUID,
    ADD COLUMN own_music_gone BOOLEAN NOT NULL DEFAULT FALSE;
