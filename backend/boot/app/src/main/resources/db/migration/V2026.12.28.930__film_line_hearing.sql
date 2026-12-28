-- Film studio: what was heard in the sound of each voice line, one row for each sound.
--
-- Rollback (revert the code too):
--   BEGIN;
--   DROP TABLE film_line_hearing;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.28.930';
--   COMMIT;

-- A row with ended_at is never written again. heard holds the words with their times and no verdict: that is worked
-- out at each read.
CREATE TABLE film_line_hearing (
    take_id      UUID        PRIMARY KEY REFERENCES film_take (id) ON DELETE CASCADE,
    film_id      UUID        NOT NULL REFERENCES film (id) ON DELETE CASCADE,
    run_id       UUID,
    started_at   TIMESTAMPTZ NOT NULL,
    ended_at     TIMESTAMPTZ,
    failure_code VARCHAR(64),
    heard        JSONB
);
CREATE INDEX film_line_hearing_film ON film_line_hearing (film_id);
CREATE INDEX film_line_hearing_open ON film_line_hearing (film_id) WHERE ended_at IS NULL;
