-- fixed.text, text.validate and save_template call no provider, so each is free. Startup refuses a registered step
-- type with no price row.
--
-- Rollback (revert the code too). Run in one transaction, including the history delete:
--   BEGIN;
--   DELETE FROM capability_pricing WHERE capability IN ('fixed.text', 'text.validate', 'save_template');
--   DELETE FROM capability_catalog WHERE capability IN ('fixed.text', 'text.validate', 'save_template');
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.23.100';
--   COMMIT;

INSERT INTO capability_pricing (capability, estimator_kind) VALUES
    ('fixed.text', 'free'),
    ('text.validate', 'free'),
    ('save_template', 'free');

-- The catalog row is what lets an admin switch the step type off.
INSERT INTO capability_catalog (capability, category, ui_group) VALUES
    ('fixed.text', 'control', 'control'),
    ('text.validate', 'analyze', 'analyze'),
    ('save_template', 'deliver', 'deliver');
