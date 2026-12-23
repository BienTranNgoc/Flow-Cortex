-- Remembered facts get a topic and who wrote their current text; what a fact said before each change is kept as
-- a numbered version that goes with the fact; and a member can switch remembering off for themselves (no row
-- means on). Existing facts start under 'other', written by learning, without earlier versions.
-- Additive only: columns with a constant default are a metadata change. The member id carries no foreign key, as
-- in chat_memory_fact. Rolling back means a forward migration dropping the two tables and the two columns.
ALTER TABLE chat_memory_fact
    ADD COLUMN topic   varchar(16) NOT NULL DEFAULT 'other'
        CHECK (topic IN ('brand', 'audience', 'style', 'content', 'work', 'other')),
    ADD COLUMN source  varchar(16) NOT NULL DEFAULT 'learned' CHECK (source IN ('learned', 'member'));

CREATE TABLE chat_memory_fact_version (
    fact_id      uuid         NOT NULL REFERENCES chat_memory_fact (id) ON DELETE CASCADE,
    version      int          NOT NULL,
    topic        varchar(16)  NOT NULL,
    label        varchar(80)  NOT NULL,
    value        varchar(300) NOT NULL,
    source       varchar(16)  NOT NULL,
    written_at   timestamptz  NOT NULL,
    replaced_at  timestamptz  NOT NULL DEFAULT now(),
    PRIMARY KEY (fact_id, version)
);

CREATE TABLE chat_memory_setting (
    owner_id    uuid         PRIMARY KEY,
    enabled     boolean      NOT NULL,
    updated_at  timestamptz  NOT NULL DEFAULT now()
);
