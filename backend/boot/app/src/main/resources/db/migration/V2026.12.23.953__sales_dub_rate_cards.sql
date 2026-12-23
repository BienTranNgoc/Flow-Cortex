-- Prices and catalogues the two capabilities of the sales dub, transcribe and compose_sales_dub. Without the
-- pricing rows the startup coverage check refuses to boot; without the catalog rows the types read as uncatalogued.
--
-- The prices are placeholders, to be confirmed before launch: 50 credits per request, as separate_audio and
-- compose_dub.
--
-- Rollback (revert the code too; valid only while no workflow holds a step of these types):
--   BEGIN;
--   DELETE FROM capability_catalog WHERE capability IN ('transcribe', 'compose_sales_dub');
--   DELETE FROM capability_pricing WHERE capability IN ('transcribe', 'compose_sales_dub');
--   DELETE FROM rate_card WHERE rate_card_ref IN ('audio.transcribe', 'video.compose_sales');
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.23.953';
--   COMMIT;

INSERT INTO rate_card (id, rate_card_ref, pricing_unit, provider_key, credits_per_unit, markup_pct, effective_from)
VALUES
    (gen_random_uuid(), 'audio.transcribe', 'per_request', 'flowcortex', 50, 0, TIMESTAMPTZ '2026-11-15 00:00:00+00'),
    (gen_random_uuid(), 'video.compose_sales', 'per_request', 'flowcortex', 50, 0, TIMESTAMPTZ '2026-11-15 00:00:00+00');

INSERT INTO capability_pricing (capability, estimator_kind, rate_card_ref, pricing_unit, provider_key)
VALUES
    ('transcribe', 'rate_card', 'audio.transcribe', 'per_request', 'flowcortex'),
    ('compose_sales_dub', 'rate_card', 'video.compose_sales', 'per_request', 'flowcortex');

INSERT INTO capability_catalog (capability, category, ui_group) VALUES
    ('transcribe', 'analyze', 'analyze'),
    ('compose_sales_dub', 'transform', 'edit');
