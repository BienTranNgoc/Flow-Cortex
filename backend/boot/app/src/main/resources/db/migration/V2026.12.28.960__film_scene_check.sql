-- Film studio: what a model saw in the clips an owner asked to have checked, one row for each clip, and what these
-- checks cost the company.
--
-- An older server does not know these tables and goes on as before.
--
-- Rollback (revert the code too; the results and the daily numbers are lost):
--   BEGIN;
--   DROP TABLE film_check_usage;
--   DROP TABLE film_scene_check;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.28.960';
--   COMMIT;

-- Being checked while ended_at is null. Ended, findings is what may be wrong ([] when nothing was found), or null when
-- the clip could not be judged; unknown_code then says why. A row with findings is never written again.
-- asked_at with take_id names one ask; claim is held by the server that asks the model, for one ask at most twice.
CREATE TABLE film_scene_check (
    take_id      UUID        PRIMARY KEY REFERENCES film_take (id) ON DELETE CASCADE,
    film_id      UUID        NOT NULL REFERENCES film (id) ON DELETE CASCADE,
    asked_at     TIMESTAMPTZ NOT NULL,
    asks         SMALLINT    NOT NULL,
    run_id       UUID,
    claim        UUID,
    claimed_at   TIMESTAMPTZ,
    claims       SMALLINT    NOT NULL DEFAULT 0,
    ended_at     TIMESTAMPTZ,
    findings     JSONB,
    unknown_code VARCHAR(64),
    rules        SMALLINT,
    model        VARCHAR(200),
    CHECK (ended_at IS NOT NULL OR findings IS NULL AND unknown_code IS NULL),
    CHECK (ended_at IS NULL OR (findings IS NULL) <> (unknown_code IS NULL))
);
CREATE INDEX film_scene_check_film ON film_scene_check (film_id);
CREATE INDEX film_scene_check_open ON film_scene_check (film_id) WHERE ended_at IS NULL;

-- checks counts the clips asked for on that day, in Vietnam, and is the member's daily limit. The tokens are added when
-- a model answers; credits is their price at that moment, and stays 0 for tokens without a known price. It names no
-- film, so it outlives one deleted for good.
CREATE TABLE film_check_usage (
    owner_id      UUID           NOT NULL,
    day           DATE           NOT NULL,
    checks        INT            NOT NULL DEFAULT 0,
    input_tokens  BIGINT         NOT NULL DEFAULT 0,
    output_tokens BIGINT         NOT NULL DEFAULT 0,
    credits       NUMERIC(18, 6) NOT NULL DEFAULT 0,
    PRIMARY KEY (owner_id, day)
);
