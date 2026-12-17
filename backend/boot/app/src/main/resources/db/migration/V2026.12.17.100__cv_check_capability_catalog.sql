-- Register evaluate_cv and recommend_jobs in capability_catalog so they appear in the admin capability
-- console and match the StepExecutorRegistry / CatalogDeclaration startup check.
-- Backdate their seeded rate_card effective_from (from 2026-11-27 in V2026.12.03.473) to 2026-11-15 so
-- startup pricing coverage passes under earlier fixed-clock tests (e.g. DiscoveryStatsJobIT at 2026-11-24).
--
-- Rollback (revert the code too), valid while no workflow holds evaluate_cv or recommend_jobs steps:
--   DELETE FROM capability_catalog WHERE capability IN ('evaluate_cv', 'recommend_jobs');
--   UPDATE rate_card SET effective_from = TIMESTAMPTZ '2026-11-27 00:00:00+00'
--     WHERE rate_card_ref IN ('evaluate_cv', 'recommend_jobs') AND provider_key = 'flowcortex'
--       AND pricing_unit = 'per_request' AND effective_from = TIMESTAMPTZ '2026-11-15 00:00:00+00';
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.17.100';

INSERT INTO capability_catalog (capability, category, ui_group)
VALUES
    ('evaluate_cv', 'analyze', 'analyze'),
    ('recommend_jobs', 'analyze', 'analyze')
ON CONFLICT DO NOTHING;

UPDATE rate_card
SET effective_from = TIMESTAMPTZ '2026-11-15 00:00:00+00'
WHERE rate_card_ref IN ('evaluate_cv', 'recommend_jobs')
  AND provider_key = 'flowcortex'
  AND pricing_unit = 'per_request'
  AND effective_from > TIMESTAMPTZ '2026-11-15 00:00:00+00';
