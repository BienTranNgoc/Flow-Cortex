-- Text model prices live on the rate card under ref 'text': one row per model and direction, priced per
-- million tokens, keyed by the model's provider and id. A row the readers would never select (no model, a
-- per-request unit, dimensions) would be a silent wrong price, so the shape is enforced here and not only in
-- the application, because rows also arrive by migration and SQL. Rows of every other ref are unaffected.
--
-- No row is inserted: the prices are entered by an admin through the text-price route.
--
-- Rollback (revert the code too). Run in one transaction, and include the history delete: without it Flyway
-- still counts this version as applied and a later roll-forward skips the migration.
--   BEGIN;
--   ALTER TABLE rate_card DROP CONSTRAINT ck_rate_card_text_shape;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.04.100';
--   COMMIT;

ALTER TABLE rate_card ADD CONSTRAINT ck_rate_card_text_shape CHECK (
    rate_card_ref <> 'text'
    OR (model_key IS NOT NULL
        AND pricing_unit IN ('per_1m_tokens_in', 'per_1m_tokens_out')
        AND dimensions IS NULL));
