-- What a film's runs need:
--   * the system workflow every run of a film item is a run of. Private, owned by nobody who can sign in, and with no
--     steps: the code that starts a run compiles them.
--   * room for more than 10 bound inputs, because a film's finishing run is given every clip and voice file.
--   * the mark of the one run whose video goes to the owner's library; the other film runs leave nothing there.
--   * the price and catalog rows of timeline_audio. Without them the startup coverage check refuses to boot. The price
--     is a placeholder, to be confirmed before launch: 50 credits per request, as concat_video.
--
-- Rollback (revert the code too; valid only while no run points at the workflow):
--   BEGIN;
--   DELETE FROM capability_catalog WHERE capability = 'timeline_audio';
--   DELETE FROM capability_pricing WHERE capability = 'timeline_audio';
--   DELETE FROM rate_card WHERE rate_card_ref = 'audio.timeline';
--   ALTER TABLE media_asset_binding DROP CONSTRAINT media_asset_binding_position_check;
--   ALTER TABLE media_asset_binding ADD CONSTRAINT media_asset_binding_position_check
--       CHECK (position BETWEEN 0 AND 9);
--   ALTER TABLE workflow_run DROP COLUMN keep_result;
--   DELETE FROM workflow WHERE id = 'b41e6a2c-8d57-4f19-a3c6-52f0d7e9b001';
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.24.190';
--   COMMIT;

INSERT INTO workflow (id, owner_id, name, is_shared, visibility, status, created_at, updated_at)
VALUES (
    'b41e6a2c-8d57-4f19-a3c6-52f0d7e9b001',
    '00000000-0000-0000-0000-000000000000',
    'Phim',
    false,
    'private',
    'published',
    clock_timestamp(),
    clock_timestamp()
) ON CONFLICT (id) DO NOTHING;

ALTER TABLE media_asset_binding DROP CONSTRAINT media_asset_binding_position_check;
ALTER TABLE media_asset_binding ADD CONSTRAINT media_asset_binding_position_check
    CHECK (position >= 0 AND position < 256);

ALTER TABLE workflow_run ADD COLUMN keep_result boolean NOT NULL DEFAULT false;

INSERT INTO rate_card (id, rate_card_ref, pricing_unit, provider_key, credits_per_unit, markup_pct, effective_from)
VALUES
    (gen_random_uuid(), 'audio.timeline', 'per_request', 'flowcortex', 50, 0, TIMESTAMPTZ '2026-11-15 00:00:00+00');

INSERT INTO capability_pricing (capability, estimator_kind, rate_card_ref, pricing_unit, provider_key)
VALUES
    ('timeline_audio', 'rate_card', 'audio.timeline', 'per_request', 'flowcortex');

INSERT INTO capability_catalog (capability, category, ui_group) VALUES
    ('timeline_audio', 'transform', 'edit');
