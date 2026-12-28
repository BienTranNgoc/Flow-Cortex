-- The price and catalog rows of hear_speech, which hears the words of one voice line. Without them the startup
-- coverage check refuses to boot. It is free, so no rate card: only runs the server makes use it, and a workflow of a
-- member that names it is refused.
--
-- Rollback (revert the code too; valid only while no run uses the capability):
--   BEGIN;
--   DELETE FROM capability_catalog WHERE capability = 'hear_speech';
--   DELETE FROM capability_pricing WHERE capability = 'hear_speech';
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.28.920';
--   COMMIT;

INSERT INTO capability_pricing (capability, estimator_kind) VALUES ('hear_speech', 'free');

INSERT INTO capability_catalog (capability, category, ui_group) VALUES ('hear_speech', 'analyze', 'analyze');
