-- A model row's price/quality tier, set by an admin and read by the workflow step-type listing. Nullable with
-- no default, so the change is metadata-only and every existing row reads NULL.
--
-- Rollback (revert the code too):
--   ALTER TABLE model_catalog DROP COLUMN tier;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.06.650';

ALTER TABLE model_catalog
    ADD COLUMN tier text NULL CHECK (tier IS NULL OR tier IN ('cheap', 'standard', 'premium', 'vn_native'));
