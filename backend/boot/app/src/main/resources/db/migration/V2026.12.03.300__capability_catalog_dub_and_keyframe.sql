-- Capability rows for the three step types the engine registers after the catalog seed (V2026.11.26.530):
-- compose_dub, generate_keyframe and lipsync_video. ui_icon stays NULL, as in the seed. Additive only.
--
-- Rollback (revert the code too), valid only while no admin has added model rows under these capabilities:
--   DELETE FROM capability_catalog WHERE capability IN ('compose_dub', 'generate_keyframe', 'lipsync_video');
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.03.300';

INSERT INTO capability_catalog (capability, category, ui_group) VALUES
    ('compose_dub', 'transform', 'edit'),
    ('generate_keyframe', 'generate', 'generate'),
    ('lipsync_video', 'transform', 'edit');
