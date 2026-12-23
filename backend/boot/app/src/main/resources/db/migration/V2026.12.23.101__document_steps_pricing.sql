-- document.read and the four export steps run inside the application and call no provider, so each is free. Startup
-- refuses a registered step type with no price row.
--
-- Rollback (revert the code too). Run in one transaction, including the history delete:
--   BEGIN;
--   DELETE FROM capability_pricing
--       WHERE capability IN ('document.read', 'xlsx.export', 'docx.export', 'pdf.export', 'csv.export');
--   DELETE FROM capability_catalog
--       WHERE capability IN ('document.read', 'xlsx.export', 'docx.export', 'pdf.export', 'csv.export');
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.23.101';
--   COMMIT;

INSERT INTO capability_pricing (capability, estimator_kind) VALUES
    ('document.read', 'free'),
    ('xlsx.export', 'free'),
    ('docx.export', 'free'),
    ('pdf.export', 'free'),
    ('csv.export', 'free');

-- The catalog row is what lets an admin switch the step type off.
INSERT INTO capability_catalog (capability, category, ui_group) VALUES
    ('document.read', 'ingest', 'input'),
    ('xlsx.export', 'deliver', 'deliver'),
    ('docx.export', 'deliver', 'deliver'),
    ('pdf.export', 'deliver', 'deliver'),
    ('csv.export', 'deliver', 'deliver');
