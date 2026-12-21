-- llm.text on Ollama: one catalog row for the locally hosted ollama/qwen2.5:3b, shipped DISABLED (an admin
-- enables it in Model catalog, llm.text, once OLLAMA_BASE_URL is set and the tag is pulled), with no tier
-- (a tier pin or the standard-tier fallback never reaches it), and its two text rate-card rows at 0 credits per
-- million tokens, so a run on it is free. Existing rows (admin edits) are left untouched via ON CONFLICT DO
-- NOTHING. The model is described in SeededModelDescriptors, which ModelRowRules and the admin text-prices
-- page need.
--
-- Rollback (revert the code too), in one transaction, valid while no workflow pins this model. Include the
-- history delete so a later roll-forward does not skip this version:
--   BEGIN;
--   DELETE FROM rate_card WHERE rate_card_ref = 'text' AND provider_key = 'ollama'
--       AND model_key = 'ollama/qwen2.5:3b';
--   DELETE FROM model_catalog WHERE capability = 'llm.text' AND model_key = 'ollama/qwen2.5:3b';
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.19.300';
--   COMMIT;

INSERT INTO model_catalog (capability, model_key, provider_key, vendor_label, maker_label, mode, enabled, tier)
VALUES ('llm.text', 'ollama/qwen2.5:3b', 'ollama', 'Ollama', 'Alibaba', 'text', false, NULL)
ON CONFLICT DO NOTHING;

-- effective_from is the rate card's epoch (V2026.11.10.100), so the price is active at any clock a test fixes.
INSERT INTO rate_card (id, rate_card_ref, pricing_unit, provider_key, model_key, credits_per_unit, markup_pct,
                       effective_from)
SELECT gen_random_uuid(), 'text', p.unit, 'ollama', 'ollama/qwen2.5:3b', 0, 0,
       TIMESTAMPTZ '2026-10-18 00:00:00+00'
FROM (VALUES ('per_1m_tokens_in'), ('per_1m_tokens_out')) AS p (unit)
ON CONFLICT DO NOTHING;
