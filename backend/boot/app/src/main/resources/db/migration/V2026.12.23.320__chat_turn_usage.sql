-- What each chat turn used: one row per turn that asked a model, keyed by its answer message. No foreign keys, so
-- the row outlives a deleted conversation. model_key is the model that answered, or the last one asked.
-- usage_state: known = the provider counted every round; partial = some round was cut or not counted, so tokens
-- and cost are a lower bound; unknown = no count at all, and the tokens are NULL rather than 0. cost_credits is
-- the price table's cost at the time of the turn (markup included, not rounded up), NULL for an unpriced model.
-- outcome 'discarded' is a turn whose answer nobody kept (its conversation was deleted while it ran).
--
-- Rollback (revert the code too):
--   DROP TABLE chat_turn_usage; DELETE FROM flyway_schema_history WHERE version = '2026.12.23.320';
CREATE TABLE chat_turn_usage (
    turn_id          uuid           PRIMARY KEY,
    member_id        uuid           NOT NULL,
    conversation_id  uuid           NOT NULL,
    model_key        text,
    outcome          varchar(16)    NOT NULL CHECK (outcome IN ('done', 'stopped', 'failed', 'discarded')),
    error_code       varchar(32),
    usage_state      varchar(8)     NOT NULL CHECK (usage_state IN ('known', 'partial', 'unknown')),
    input_tokens     bigint         CHECK (input_tokens >= 0),
    output_tokens    bigint         CHECK (output_tokens >= 0),
    cost_credits     numeric(18, 6) CHECK (cost_credits >= 0),
    created_at       timestamptz    NOT NULL DEFAULT now(),
    CONSTRAINT ck_chat_turn_usage_counts CHECK (
        (usage_state = 'unknown' AND input_tokens IS NULL AND output_tokens IS NULL AND cost_credits IS NULL)
        OR (usage_state <> 'unknown' AND input_tokens IS NOT NULL AND output_tokens IS NOT NULL))
);

CREATE INDEX idx_chat_turn_usage_created_at ON chat_turn_usage (created_at);
CREATE INDEX idx_chat_turn_usage_member ON chat_turn_usage (member_id, created_at);
