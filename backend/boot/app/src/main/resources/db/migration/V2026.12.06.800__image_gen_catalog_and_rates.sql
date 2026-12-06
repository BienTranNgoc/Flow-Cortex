-- image.gen: the catalog row, the eight image model rows and their per-image prices.
--
-- Catalog: one capability row and one model row per image model key the image port serves, provider key = the
-- adapter's provider. Rows already there (an admin edit) are left unchanged. No tier is seeded.
--
-- Prices (rate_card ref 'image.gen', unit per_image, credits per image): imagen-4 20, ideogram-v3-turbo 30,
-- ideogram-v3-default 60, ideogram-v3-quality 90, nano-banana 40, nano-banana-2-lite 40, nano-banana-2 70,
-- nano-banana-pro 140, and one model-less list-price row of 40 (provider 'flowcortex') that capability_pricing maps.
-- THESE ARE PLACEHOLDERS (open for Master): the ratios follow the vendors' per-image prices Xood records ($0.02,
-- $0.03/$0.06/$0.09, $0.039); the three Gemini rows have no recorded price and are set by ratio. Credits default
-- to off. To change a price: UPDATE the open row SET effective_to = T; INSERT the new row with effective_from = T,
-- open-ended, in the same migration (see V2026.11.10.100__rate_card.sql).
--
-- Rollback (revert the code too), in one transaction, valid while no workflow holds an image.gen step
-- (SELECT DISTINCT workflow_id FROM workflow_step WHERE type = 'image.gen') and no ledger entry priced by these
-- rows is needed. Include the history delete so a later roll-forward does not skip this version:
--   BEGIN;
--   DELETE FROM model_catalog WHERE capability = 'image.gen';
--   DELETE FROM capability_pricing WHERE capability = 'image.gen';
--   DELETE FROM rate_card WHERE rate_card_ref = 'image.gen';
--   DELETE FROM capability_catalog WHERE capability = 'image.gen';
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.06.800';
--   COMMIT;

INSERT INTO capability_catalog (capability, category, ui_group)
VALUES ('image.gen', 'generate', 'generate')
ON CONFLICT DO NOTHING;

INSERT INTO model_catalog (capability, model_key, provider_key, vendor_label, maker_label, mode)
VALUES
    ('image.gen', 'nano-banana', 'fal', 'fal', 'Google', 'image'),
    ('image.gen', 'imagen-4', 'fal', 'fal', 'Google', 'image'),
    ('image.gen', 'nano-banana-pro', 'gemini-image', 'Google', 'Google', 'image'),
    ('image.gen', 'nano-banana-2', 'gemini-image', 'Google', 'Google', 'image'),
    ('image.gen', 'nano-banana-2-lite', 'gemini-image', 'Google', 'Google', 'image'),
    ('image.gen', 'ideogram-v3-turbo', 'ideogram', 'Ideogram', 'Ideogram', 'image'),
    ('image.gen', 'ideogram-v3-default', 'ideogram', 'Ideogram', 'Ideogram', 'image'),
    ('image.gen', 'ideogram-v3-quality', 'ideogram', 'Ideogram', 'Ideogram', 'image')
ON CONFLICT DO NOTHING;

INSERT INTO rate_card (id, rate_card_ref, pricing_unit, provider_key, model_key, credits_per_unit, markup_pct,
                       effective_from)
VALUES
    (gen_random_uuid(), 'image.gen', 'per_image', 'flowcortex', NULL, 40, 0, TIMESTAMPTZ '2026-12-06 00:00:00+00'),
    (gen_random_uuid(), 'image.gen', 'per_image', 'fal', 'nano-banana', 40, 0, TIMESTAMPTZ '2026-12-06 00:00:00+00'),
    (gen_random_uuid(), 'image.gen', 'per_image', 'fal', 'imagen-4', 20, 0, TIMESTAMPTZ '2026-12-06 00:00:00+00'),
    (gen_random_uuid(), 'image.gen', 'per_image', 'gemini-image', 'nano-banana-pro', 140, 0,
        TIMESTAMPTZ '2026-12-06 00:00:00+00'),
    (gen_random_uuid(), 'image.gen', 'per_image', 'gemini-image', 'nano-banana-2', 70, 0,
        TIMESTAMPTZ '2026-12-06 00:00:00+00'),
    (gen_random_uuid(), 'image.gen', 'per_image', 'gemini-image', 'nano-banana-2-lite', 40, 0,
        TIMESTAMPTZ '2026-12-06 00:00:00+00'),
    (gen_random_uuid(), 'image.gen', 'per_image', 'ideogram', 'ideogram-v3-turbo', 30, 0,
        TIMESTAMPTZ '2026-12-06 00:00:00+00'),
    (gen_random_uuid(), 'image.gen', 'per_image', 'ideogram', 'ideogram-v3-default', 60, 0,
        TIMESTAMPTZ '2026-12-06 00:00:00+00'),
    (gen_random_uuid(), 'image.gen', 'per_image', 'ideogram', 'ideogram-v3-quality', 90, 0,
        TIMESTAMPTZ '2026-12-06 00:00:00+00')
ON CONFLICT DO NOTHING;

INSERT INTO capability_pricing (capability, estimator_kind, rate_card_ref, pricing_unit, provider_key, quantity_params)
VALUES ('image.gen', 'rate_card', 'image.gen', 'per_image', 'flowcortex', ARRAY['numImages'])
ON CONFLICT DO NOTHING;
