-- Film studio: the clip of a scene that its owner put in use.
--
-- Rollback (revert the code too). Every scene then uses its newest clip again, also where an earlier one was chosen.
--   BEGIN;
--   ALTER TABLE film_take DROP COLUMN chosen_over;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.28.910';
--   COMMIT;

-- On the chosen try alone: the highest number of a try of the item asked for until then. Only a later one comes into
-- use by itself. Null everywhere: the newest succeeded try is in use, as for every film stored before.
ALTER TABLE film_take
    ADD COLUMN chosen_over INTEGER;
