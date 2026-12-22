-- data_store.set calls no provider, so it is free. Startup refuses a registered step type with no price row.
--
-- Rollback (revert the code too). Run in one transaction, including the history delete:
--   BEGIN;
--   DELETE FROM capability_pricing WHERE capability = 'data_store.set';
--   DELETE FROM capability_catalog WHERE capability = 'data_store.set';
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.23.204';
--   COMMIT;

INSERT INTO capability_pricing (capability, estimator_kind) VALUES ('data_store.set', 'free');

-- The catalog row is what lets an admin switch the step type off.
INSERT INTO capability_catalog (capability, category, ui_group) VALUES ('data_store.set', 'deliver', 'deliver');
