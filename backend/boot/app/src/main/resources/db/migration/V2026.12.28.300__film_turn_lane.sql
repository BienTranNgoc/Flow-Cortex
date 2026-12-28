-- A shot film can have pictures drawn again, so the kind of work it waits a turn for is stored with the wait.
--
-- Rollback (revert the code too):
--   BEGIN;
--   ALTER TABLE film DROP COLUMN turn_lane;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.28.300';
--   COMMIT;

ALTER TABLE film ADD COLUMN turn_lane VARCHAR(8);
