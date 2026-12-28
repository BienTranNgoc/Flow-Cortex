-- The scripts each owner had written on a day, for the daily limit. The day is the calendar day in Vietnam.
--
-- Rollback (revert the code too):
--   BEGIN;
--   DROP TABLE film_script_usage;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.25.100';
--   COMMIT;

CREATE TABLE film_script_usage (
    owner_id UUID    NOT NULL,
    day      DATE    NOT NULL,
    count    INTEGER NOT NULL,
    PRIMARY KEY (owner_id, day)
);
