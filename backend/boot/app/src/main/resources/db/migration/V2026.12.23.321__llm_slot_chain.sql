-- The model order an admin chose for a slot, first model first. Only the slot 'chat' is stored today; no row means
-- the slot runs on its configured default (flowcortex.chat.model). Who changed it is in the admin audit log.
--
-- Rollback (revert the code too):
--   DROP TABLE llm_slot_chain; DELETE FROM flyway_schema_history WHERE version = '2026.12.23.321';
CREATE TABLE llm_slot_chain (
    slot        varchar(64)  PRIMARY KEY,
    models      text[]       NOT NULL CHECK (cardinality(models) BETWEEN 1 AND 5),
    updated_at  timestamptz  NOT NULL
);
