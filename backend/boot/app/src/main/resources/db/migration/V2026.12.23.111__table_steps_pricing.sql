-- table.compute and table.chart run inside the application and call no provider, so each is free. Startup refuses a
-- registered step type with no price row.
--
-- Rollback (revert the code too). Run in one transaction, including the history delete:
--   BEGIN;
--   DELETE FROM capability_pricing WHERE capability IN ('table.compute', 'table.chart');
--   DELETE FROM capability_catalog WHERE capability IN ('table.compute', 'table.chart');
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.23.111';
--   COMMIT;

INSERT INTO capability_pricing (capability, estimator_kind) VALUES
    ('table.compute', 'free'),
    ('table.chart', 'free');

-- The catalog row is what lets an admin switch the step type off.
INSERT INTO capability_catalog (capability, category, ui_group) VALUES
    ('table.compute', 'analyze', 'analyze'),
    ('table.chart', 'analyze', 'analyze');
