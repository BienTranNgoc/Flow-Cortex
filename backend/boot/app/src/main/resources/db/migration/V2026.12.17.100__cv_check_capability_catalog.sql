-- Register evaluate_cv and recommend_jobs in capability_catalog so they appear in the admin capability
-- console and match the StepExecutorRegistry / CatalogDeclaration startup check.
-- Pricing rows already exist in V2026.12.03.473__cv_check_pricing.sql.
--
-- Rollback (revert the code too), valid while no workflow holds evaluate_cv or recommend_jobs steps:
--   DELETE FROM capability_catalog WHERE capability IN ('evaluate_cv', 'recommend_jobs');
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.17.100';

INSERT INTO capability_catalog (capability, category, ui_group)
VALUES
    ('evaluate_cv', 'analyze', 'analyze'),
    ('recommend_jobs', 'analyze', 'analyze')
ON CONFLICT DO NOTHING;
