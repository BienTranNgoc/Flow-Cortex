-- A member's wording for a Chinese phrase in later dubs; declined marks one never to suggest again.
CREATE TABLE dub_rule (
    id          uuid         PRIMARY KEY,
    owner_id    uuid         NOT NULL,
    zh          varchar(12)  NOT NULL,
    vi          varchar(40)  NOT NULL,
    declined    boolean      NOT NULL,
    created_at  timestamptz  NOT NULL,
    UNIQUE (owner_id, zh, vi)
);

-- One remembered wording per phrase; any number may be declined.
CREATE UNIQUE INDEX dub_rule_remembered_key ON dub_rule (owner_id, zh) WHERE NOT declined;

-- What was suggested after a run's review, [{zh, vi}]. The row also marks that the AI was asked.
CREATE TABLE dub_rule_suggestion (
    run_id      uuid         PRIMARY KEY REFERENCES workflow_run (id) ON DELETE CASCADE,
    failed      boolean      NOT NULL,
    pairs       jsonb        NOT NULL,
    created_at  timestamptz  NOT NULL
);
