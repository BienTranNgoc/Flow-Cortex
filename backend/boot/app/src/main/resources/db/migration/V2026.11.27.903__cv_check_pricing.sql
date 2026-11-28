-- evaluate_cv (one CV evaluation) and recommend_jobs (one job recommendation) are charged per request by the
-- CV check endpoints, each under its own capability: 3 and 1 credits. Both are priced like a step type, from a
-- per-request rate card of the platform.
--
-- Rollback (revert the code too; the endpoints refuse a call they cannot price). Run in one transaction,
-- including the history delete, so a later roll-forward does not skip this version:
--   BEGIN;
--   DELETE FROM capability_pricing WHERE capability IN ('evaluate_cv', 'recommend_jobs');
--   DELETE FROM rate_card WHERE rate_card_ref IN ('evaluate_cv', 'recommend_jobs');
--   DELETE FROM flyway_schema_history WHERE version = '2026.11.27.903';
--   COMMIT;

INSERT INTO rate_card (id, rate_card_ref, pricing_unit, provider_key, credits_per_unit, markup_pct, effective_from)
VALUES
    (gen_random_uuid(), 'evaluate_cv', 'per_request', 'flowcortex', 3, 0, TIMESTAMPTZ '2026-11-27 00:00:00+00'),
    (gen_random_uuid(), 'recommend_jobs', 'per_request', 'flowcortex', 1, 0, TIMESTAMPTZ '2026-11-27 00:00:00+00');

INSERT INTO capability_pricing (capability, estimator_kind, rate_card_ref, pricing_unit, provider_key)
VALUES
    ('evaluate_cv', 'rate_card', 'evaluate_cv', 'per_request', 'flowcortex'),
    ('recommend_jobs', 'rate_card', 'recommend_jobs', 'per_request', 'flowcortex');
