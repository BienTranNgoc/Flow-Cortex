-- Chat memory: what Nodi remembers about a member (chat_memory_fact), and on each conversation the cursor of
-- the last message a learning pass examined, the debounced due marker, its claim lease and the member stage.
-- Additive only: a new table and new columns that are nullable or defaulted; nothing existing is dropped or
-- narrowed, and the code ignores the columns while remembering is off. Owner ids carry no foreign key, as in
-- chat_conversation. Nothing here rewrites an existing row, so the ALTER's lock is short (the CHECK on the new,
-- all-NULL column is one read pass); V2026.12.06.201 moves existing cursors to the latest message and builds
-- the due index outside a transaction. Rolling back means a forward migration dropping the index, the four columns and
-- chat_memory_fact; remembered facts are lost, conversations are untouched.
CREATE TABLE chat_memory_fact (
    id          uuid         PRIMARY KEY,
    owner_id    uuid         NOT NULL,
    fact_key    varchar(64)  NOT NULL,
    label       varchar(80)  NOT NULL,
    value       varchar(300) NOT NULL,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    updated_at  timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_chat_memory_fact_key UNIQUE (owner_id, fact_key)
);

CREATE INDEX idx_chat_memory_fact_owner_updated ON chat_memory_fact (owner_id, updated_at DESC, id DESC);

-- NOT NULL DEFAULT constant and nullable columns are metadata-only changes.
ALTER TABLE chat_conversation
    ADD COLUMN memory_through_seq  int          NOT NULL DEFAULT 0,
    ADD COLUMN memory_due_at       timestamptz,
    ADD COLUMN memory_lease_until  timestamptz,
    ADD COLUMN member_stage        varchar(16)  CHECK (member_stage IN ('new', 'activating', 'returning'));
