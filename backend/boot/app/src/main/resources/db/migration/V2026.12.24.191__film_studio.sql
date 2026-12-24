-- Film studio: a film, the items of its script and the tries at each item. Owner and run ids are plain columns:
-- no foreign key reaches into another module's tables.
--
-- Rollback (revert the code too):
--   BEGIN;
--   DROP TABLE film_take, film_line, film_scene, film_place, film_character, film;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.24.191';
--   COMMIT;

CREATE TABLE film (
    id                   UUID         PRIMARY KEY,
    owner_id             UUID         NOT NULL,
    request_key          VARCHAR(100) NOT NULL,
    title                VARCHAR(120),
    given_input          JSONB        NOT NULL,
    input                JSONB        NOT NULL,
    style                VARCHAR(32)  NOT NULL,
    frame                VARCHAR(8)   NOT NULL,
    models               JSONB        NOT NULL,
    recipe_version       INTEGER      NOT NULL,
    ceiling_credits      BIGINT,
    script_state         VARCHAR(16)  NOT NULL,
    writing_claim        UUID,
    writing_claimed_at   TIMESTAMPTZ,
    script_attempts      SMALLINT     NOT NULL DEFAULT 0,
    script               JSONB,
    left_out             JSONB,
    narrator_voice       VARCHAR(80),
    failure_code         VARCHAR(64),
    failed_at            TIMESTAMPTZ,
    shoot_agreed_credits BIGINT,
    shoot_started_at     TIMESTAMPTZ,
    -- False while nothing happens until the owner presses: the sweep then leaves the film alone.
    moving               BOOLEAN      NOT NULL DEFAULT TRUE,
    swept_at             TIMESTAMPTZ,
    created_at          TIMESTAMPTZ  NOT NULL,
    updated_at           TIMESTAMPTZ  NOT NULL,
    CONSTRAINT film_owner_request_key UNIQUE (owner_id, request_key),
    CONSTRAINT film_script_state_check CHECK (script_state IN ('writing', 'written', 'failed'))
);
CREATE INDEX film_owner_newest ON film (owner_id, created_at DESC);
CREATE INDEX film_moving ON film (swept_at NULLS FIRST, created_at) WHERE moving;

CREATE TABLE film_character (
    id         UUID         PRIMARY KEY,
    film_id    UUID         NOT NULL REFERENCES film (id) ON DELETE CASCADE,
    position   SMALLINT     NOT NULL,
    script_key VARCHAR(40)  NOT NULL,
    name       VARCHAR(80)  NOT NULL,
    look       TEXT         NOT NULL,
    voice      VARCHAR(80),
    UNIQUE (film_id, position)
);

CREATE TABLE film_place (
    id         UUID         PRIMARY KEY,
    film_id    UUID         NOT NULL REFERENCES film (id) ON DELETE CASCADE,
    position   SMALLINT     NOT NULL,
    script_key VARCHAR(40)  NOT NULL,
    name       VARCHAR(80)  NOT NULL,
    look       TEXT         NOT NULL,
    UNIQUE (film_id, position)
);

CREATE TABLE film_scene (
    id                  UUID         PRIMARY KEY,
    film_id             UUID         NOT NULL REFERENCES film (id) ON DELETE CASCADE,
    position            SMALLINT     NOT NULL,
    place_id            UUID         NOT NULL REFERENCES film_place (id) ON DELETE CASCADE,
    seconds             SMALLINT     NOT NULL,
    time_of_day         VARCHAR(16)  NOT NULL,
    summary             VARCHAR(160) NOT NULL,
    picture_description TEXT         NOT NULL,
    motion_description  TEXT         NOT NULL,
    character_ids       JSONB        NOT NULL,
    UNIQUE (film_id, position)
);

CREATE TABLE film_line (
    id         UUID         PRIMARY KEY,
    film_id    UUID         NOT NULL REFERENCES film (id) ON DELETE CASCADE,
    scene_id   UUID         NOT NULL REFERENCES film_scene (id) ON DELETE CASCADE,
    position   SMALLINT     NOT NULL,
    speaker_id UUID         REFERENCES film_character (id) ON DELETE CASCADE,
    words      VARCHAR(240) NOT NULL,
    manner     VARCHAR(40)  NOT NULL,
    UNIQUE (film_id, position)
);

-- item_id is a character, place, scene or line of the film, or the film itself; item_kind says which.
CREATE TABLE film_take (
    id              UUID         PRIMARY KEY,
    film_id         UUID         NOT NULL REFERENCES film (id) ON DELETE CASCADE,
    item_kind       VARCHAR(16)  NOT NULL,
    item_id         UUID         NOT NULL,
    try_number      INTEGER      NOT NULL,
    status          VARCHAR(16)  NOT NULL,
    run_id          UUID,
    failure_code    VARCHAR(64),
    failure_message TEXT,
    output_bucket   TEXT,
    output_key      TEXT,
    output_mime     VARCHAR(100),
    duration_ms     INTEGER,
    credits         BIGINT,
    created_at      TIMESTAMPTZ  NOT NULL,
    finished_at     TIMESTAMPTZ,
    CONSTRAINT film_take_number UNIQUE (item_id, item_kind, try_number)
);
CREATE UNIQUE INDEX film_take_one_open ON film_take (item_id, item_kind) WHERE status IN ('starting', 'running');
CREATE INDEX film_take_film ON film_take (film_id);
