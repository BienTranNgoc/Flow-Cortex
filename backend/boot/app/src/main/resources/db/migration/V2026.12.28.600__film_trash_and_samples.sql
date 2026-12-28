-- Film studio: a film in the Trash, a name its owner typed, and films shown to members as samples.
--
-- Rollback (revert the code too):
--   BEGIN;
--   DELETE FROM permission WHERE key = 'content.film_sample.manage';
--   DELETE FROM trash_entry WHERE item_type = 'film';
--   ALTER TABLE film DROP COLUMN deleted_at, DROP COLUMN title_given, DROP COLUMN sample_at,
--                    DROP COLUMN sample_by, DROP COLUMN sample_name;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.28.600';
--   COMMIT;

ALTER TABLE film
    ADD COLUMN deleted_at  TIMESTAMPTZ,
    ADD COLUMN title_given BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN sample_at   TIMESTAMPTZ,
    ADD COLUMN sample_by   UUID,
    ADD COLUMN sample_name VARCHAR(120);

CREATE INDEX film_sample ON film (sample_at) WHERE sample_at IS NOT NULL;

-- Granted to no role; the super admin holds every key.
INSERT INTO permission (key, module, feature, action, super_admin_only, sort_order)
SELECT 'content.film_sample.manage', 'content', 'film_sample', 'manage', false, COALESCE(MAX(sort_order), 0) + 1
FROM permission;
