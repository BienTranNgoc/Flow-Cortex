-- Failure counts and cooldowns of language models, shared by all backend instances. One row per model
-- ever configured; a row is rewritten in place, so the table needs no sweep. Time columns hold the
-- database clock, so instance clock skew cannot split a failure window.
CREATE TABLE llm_model_cooldown (
    model_key         TEXT        PRIMARY KEY CHECK (length(model_key) BETWEEN 1 AND 128),
    vendor            TEXT        NOT NULL CHECK (vendor IN ('gemini', 'ark')),
    window_started_at TIMESTAMPTZ NOT NULL,
    failures          INT         NOT NULL CHECK (failures >= 1),
    cooling_until     TIMESTAMPTZ,
    reason            TEXT,
    updated_at        TIMESTAMPTZ NOT NULL
);

CREATE INDEX llm_model_cooldown_cooling_until_idx ON llm_model_cooldown (cooling_until);
