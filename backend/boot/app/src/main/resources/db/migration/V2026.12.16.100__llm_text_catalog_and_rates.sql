-- llm.text: capability catalog row, seeded Gemini text model rows with tiers, per-model token rate cards
-- under ref 'text', and the model-less fallback list-price row mapped by capability_pricing.
--
-- Catalog: only model keys present in SeededModelDescriptors (and accepted by GeminiModelList) are seeded so
-- every enabled mode='text' row satisfies ModelRowRules. Existing rows (admin edits) are left untouched via
-- ON CONFLICT DO NOTHING.
--
-- Prices (PLACEHOLDERS — adjustable live via the Admin TextPrices API):
--   rate_card ref 'text' (per 1M tokens, provider 'gemini', dimensions NULL, satisfying ck_rate_card_text_shape):
--     gemini-3.5-flash-lite (tier 'cheap'):    per_1m_tokens_in = 500,  per_1m_tokens_out = 2000
--     gemini-3.8-flash      (tier 'standard'): per_1m_tokens_in = 2000, per_1m_tokens_out = 8000
--   rate_card ref 'llm.text' (model-less per_request list price for capability_pricing / step-types):
--     provider 'flowcortex', model_key NULL: 6 credits
--
-- Rollback (revert the code too), in one transaction, valid while no workflow holds an llm.text step
-- (SELECT DISTINCT workflow_id FROM workflow_step WHERE type = 'llm.text') and no ledger entry priced by these
-- rows is needed. Include the history delete so a later roll-forward does not skip this version:
--   BEGIN;
--   DELETE FROM model_catalog WHERE capability = 'llm.text';
--   DELETE FROM capability_pricing WHERE capability = 'llm.text';
--   DELETE FROM rate_card WHERE rate_card_ref = 'llm.text';
--   DELETE FROM rate_card WHERE rate_card_ref = 'text' AND provider_key = 'gemini'
--       AND model_key IN ('gemini-3.5-flash-lite', 'gemini-3.8-flash')
--       AND effective_from = TIMESTAMPTZ '2026-10-18 00:00:00+00';
--   DELETE FROM capability_catalog WHERE capability = 'llm.text';
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.16.100';
--   COMMIT;

INSERT INTO capability_catalog (capability, category, ui_group)
VALUES ('llm.text', 'generate', 'generate')
ON CONFLICT DO NOTHING;

INSERT INTO model_catalog (capability, model_key, provider_key, vendor_label, maker_label, mode, tier)
VALUES
    ('llm.text', 'gemini-3.5-flash-lite', 'gemini', 'Google', 'Google', 'text', 'cheap'),
    ('llm.text', 'gemini-3.8-flash', 'gemini', 'Google', 'Google', 'text', 'standard')
ON CONFLICT DO NOTHING;

-- effective_from is the rate card's epoch (V2026.11.10.100), so the price is active at any clock a test fixes.
INSERT INTO rate_card (id, rate_card_ref, pricing_unit, provider_key, model_key, credits_per_unit, markup_pct,
                       effective_from)
SELECT gen_random_uuid(), 'text', p.unit, 'gemini', p.model, p.credits, 0,
       TIMESTAMPTZ '2026-10-18 00:00:00+00'
FROM (VALUES
    ('gemini-3.5-flash-lite', 'per_1m_tokens_in',  500),
    ('gemini-3.5-flash-lite', 'per_1m_tokens_out', 2000),
    ('gemini-3.8-flash',      'per_1m_tokens_in',  2000),
    ('gemini-3.8-flash',      'per_1m_tokens_out', 8000)
) AS p (model, unit, credits)
ON CONFLICT DO NOTHING;

INSERT INTO rate_card (id, rate_card_ref, pricing_unit, provider_key, model_key, credits_per_unit, markup_pct,
                       effective_from)
VALUES (gen_random_uuid(), 'llm.text', 'per_request', 'flowcortex', NULL, 6, 0,
        TIMESTAMPTZ '2026-10-18 00:00:00+00')
ON CONFLICT DO NOTHING;

INSERT INTO capability_pricing (capability, estimator_kind, rate_card_ref, pricing_unit, provider_key)
VALUES ('llm.text', 'rate_card', 'llm.text', 'per_request', 'flowcortex')
ON CONFLICT DO NOTHING;
