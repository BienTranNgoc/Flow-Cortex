-- Prices and catalogues the eleven video-operation capabilities the media engine registers together:
-- inspect, contact_sheet, detect_shots, still, flip, reframe, derive, grade_match, concat_video,
-- caption_burn and clean_overlay. Each gets one rate_card row (per request, from the compose_dub date
-- so the startup coverage check passes), one capability_pricing mapping and one capability_catalog
-- row. Without the pricing rows the startup coverage check refuses to boot; without the catalog rows
-- ModelCatalogCoverageIT reports the types as uncatalogued.
--
-- The prices are placeholders, to be confirmed before launch: 10 credits for the three analyses
-- (inspect, contact_sheet, detect_shots), 50 for the other eight. ui_icon stays NULL, as in the
-- catalog seed.
--
-- To change a price: UPDATE the open row SET effective_to = T; INSERT the new row with
-- effective_from = T, open-ended, in the same migration (see V2026.11.10.100__rate_card.sql).
--
-- Rollback (revert the code too; run in one transaction, valid only while no workflow holds a step of
-- these types and no admin has added model rows under these capabilities; the history delete lets a
-- later roll-forward re-run this version):
--   BEGIN;
--   DELETE FROM capability_catalog WHERE capability IN ('inspect', 'contact_sheet', 'detect_shots', 'still',
--       'flip', 'reframe', 'derive', 'grade_match', 'concat_video', 'caption_burn', 'clean_overlay');
--   DELETE FROM capability_pricing WHERE capability IN ('inspect', 'contact_sheet', 'detect_shots', 'still',
--       'flip', 'reframe', 'derive', 'grade_match', 'concat_video', 'caption_burn', 'clean_overlay');
--   DELETE FROM rate_card WHERE rate_card_ref IN ('video.inspect', 'video.contact_sheet', 'video.detect_shots',
--       'video.still', 'video.flip', 'video.reframe', 'video.derive', 'video.grade_match', 'video.concat',
--       'video.caption_burn', 'image.clean_overlay');
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.06.700';
--   COMMIT;

INSERT INTO rate_card (id, rate_card_ref, pricing_unit, provider_key, credits_per_unit, markup_pct, effective_from)
VALUES
    (gen_random_uuid(), 'video.inspect', 'per_request', 'flowcortex', 10, 0, TIMESTAMPTZ '2026-11-15 00:00:00+00'),
    (gen_random_uuid(), 'video.contact_sheet', 'per_request', 'flowcortex', 10, 0, TIMESTAMPTZ '2026-11-15 00:00:00+00'),
    (gen_random_uuid(), 'video.detect_shots', 'per_request', 'flowcortex', 10, 0, TIMESTAMPTZ '2026-11-15 00:00:00+00'),
    (gen_random_uuid(), 'video.still', 'per_request', 'flowcortex', 50, 0, TIMESTAMPTZ '2026-11-15 00:00:00+00'),
    (gen_random_uuid(), 'video.flip', 'per_request', 'flowcortex', 50, 0, TIMESTAMPTZ '2026-11-15 00:00:00+00'),
    (gen_random_uuid(), 'video.reframe', 'per_request', 'flowcortex', 50, 0, TIMESTAMPTZ '2026-11-15 00:00:00+00'),
    (gen_random_uuid(), 'video.derive', 'per_request', 'flowcortex', 50, 0, TIMESTAMPTZ '2026-11-15 00:00:00+00'),
    (gen_random_uuid(), 'video.grade_match', 'per_request', 'flowcortex', 50, 0, TIMESTAMPTZ '2026-11-15 00:00:00+00'),
    (gen_random_uuid(), 'video.concat', 'per_request', 'flowcortex', 50, 0, TIMESTAMPTZ '2026-11-15 00:00:00+00'),
    (gen_random_uuid(), 'video.caption_burn', 'per_request', 'flowcortex', 50, 0, TIMESTAMPTZ '2026-11-15 00:00:00+00'),
    (gen_random_uuid(), 'image.clean_overlay', 'per_request', 'flowcortex', 50, 0, TIMESTAMPTZ '2026-11-15 00:00:00+00');

INSERT INTO capability_pricing (capability, estimator_kind, rate_card_ref, pricing_unit, provider_key)
VALUES
    ('inspect', 'rate_card', 'video.inspect', 'per_request', 'flowcortex'),
    ('contact_sheet', 'rate_card', 'video.contact_sheet', 'per_request', 'flowcortex'),
    ('detect_shots', 'rate_card', 'video.detect_shots', 'per_request', 'flowcortex'),
    ('still', 'rate_card', 'video.still', 'per_request', 'flowcortex'),
    ('flip', 'rate_card', 'video.flip', 'per_request', 'flowcortex'),
    ('reframe', 'rate_card', 'video.reframe', 'per_request', 'flowcortex'),
    ('derive', 'rate_card', 'video.derive', 'per_request', 'flowcortex'),
    ('grade_match', 'rate_card', 'video.grade_match', 'per_request', 'flowcortex'),
    ('concat_video', 'rate_card', 'video.concat', 'per_request', 'flowcortex'),
    ('caption_burn', 'rate_card', 'video.caption_burn', 'per_request', 'flowcortex'),
    ('clean_overlay', 'rate_card', 'image.clean_overlay', 'per_request', 'flowcortex');

INSERT INTO capability_catalog (capability, category, ui_group) VALUES
    ('inspect', 'analyze', 'analyze'),
    ('contact_sheet', 'analyze', 'analyze'),
    ('detect_shots', 'analyze', 'analyze'),
    ('still', 'transform', 'generate'),
    ('flip', 'transform', 'edit'),
    ('reframe', 'transform', 'edit'),
    ('derive', 'transform', 'edit'),
    ('grade_match', 'transform', 'edit'),
    ('concat_video', 'transform', 'edit'),
    ('caption_burn', 'transform', 'edit'),
    ('clean_overlay', 'transform', 'edit');
