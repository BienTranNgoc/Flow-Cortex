-- image.gen on the self-hosted image server: one catalog row for flux-schnell (FLUX.1-schnell, Apache-2.0),
-- shipped DISABLED (an admin enables it in Model catalog, image.gen, once SELFHOST_IMAGE_BASE_URL points at a
-- running server), with no tier (a tier pin or the standard-tier fallback never reaches it), and one per-image
-- rate-card row at 0 credits, so a run on it is free. Rows already there (an admin edit) are left untouched via
-- ON CONFLICT DO NOTHING. The provider key is the adapter's: selfhost-image.
--
-- Rollback (revert the code too), in one transaction, valid while no workflow pins this model. Include the
-- history delete so a later roll-forward does not skip this version:
--   BEGIN;
--   DELETE FROM rate_card WHERE rate_card_ref = 'image.gen' AND provider_key = 'selfhost-image'
--       AND model_key = 'flux-schnell';
--   DELETE FROM model_catalog WHERE capability = 'image.gen' AND model_key = 'flux-schnell';
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.22.300';
--   COMMIT;

INSERT INTO model_catalog (capability, model_key, provider_key, vendor_label, maker_label, mode, enabled, tier)
VALUES ('image.gen', 'flux-schnell', 'selfhost-image', 'Self-hosted', 'Black Forest Labs', 'image', false, NULL)
ON CONFLICT DO NOTHING;

-- effective_from is the rate card's epoch (V2026.11.10.100), so the price is active at any clock a test fixes.
INSERT INTO rate_card (id, rate_card_ref, pricing_unit, provider_key, model_key, credits_per_unit, markup_pct,
                       effective_from)
VALUES (gen_random_uuid(), 'image.gen', 'per_image', 'selfhost-image', 'flux-schnell', 0, 0,
        TIMESTAMPTZ '2026-10-18 00:00:00+00')
ON CONFLICT DO NOTHING;
