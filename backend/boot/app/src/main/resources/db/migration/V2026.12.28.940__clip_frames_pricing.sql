-- The price and catalog rows of clip_frames, which takes a few frames of one clip as one picture. Without them the
-- startup coverage check refuses to boot. It is free, so no rate card: only runs the server makes use it, and a
-- workflow of a member that names it is refused.
--
-- Rollback (revert the code too; valid only while no run uses the capability):
--   BEGIN;
--   DELETE FROM capability_catalog WHERE capability = 'clip_frames';
--   DELETE FROM capability_pricing WHERE capability = 'clip_frames';
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.28.940';
--   COMMIT;

INSERT INTO capability_pricing (capability, estimator_kind) VALUES ('clip_frames', 'free');

INSERT INTO capability_catalog (capability, category, ui_group) VALUES ('clip_frames', 'analyze', 'analyze');
