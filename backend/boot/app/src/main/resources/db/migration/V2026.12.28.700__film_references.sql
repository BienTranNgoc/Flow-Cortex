-- Film studio: the pictures a film is drawn from, and the confirmation for pictures of real people.
--
-- Rollback (revert the code too). Dropping film_people_confirmation destroys proof: export it first.
--   BEGIN;
--   DELETE FROM role_permission WHERE permission_key = 'content.film_confirmation.view';
--   DELETE FROM permission WHERE key = 'content.film_confirmation.view';
--   ALTER TABLE film_character DROP COLUMN reference_id;
--   ALTER TABLE film_place DROP COLUMN reference_id;
--   DROP TABLE film_reference, film_people_confirmation;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.28.700';
--   COMMIT;

-- The id is also the name of the film's own copy in the store.
CREATE TABLE film_reference (
    id      UUID     PRIMARY KEY,
    film_id UUID     NOT NULL REFERENCES film (id) ON DELETE CASCADE,
    number  SMALLINT NOT NULL,
    UNIQUE (film_id, number)
);

ALTER TABLE film_character ADD COLUMN reference_id UUID REFERENCES film_reference (id) ON DELETE SET NULL;
ALTER TABLE film_place ADD COLUMN reference_id UUID REFERENCES film_reference (id) ON DELETE SET NULL;

-- No foreign key: the confirmation is kept after the film is deleted for good.
CREATE TABLE film_people_confirmation (
    film_id      UUID        PRIMARY KEY,
    owner_id     UUID        NOT NULL,
    confirmed_at TIMESTAMPTZ NOT NULL,
    language     VARCHAR(8)  NOT NULL,
    text         TEXT        NOT NULL,
    picture_ids  JSONB       NOT NULL
);

-- Granted to no role; the super admin holds every key.
INSERT INTO permission (key, module, feature, action, super_admin_only, sort_order)
SELECT 'content.film_confirmation.view', 'content', 'film_confirmation', 'view', false,
       COALESCE(MAX(sort_order), 0) + 1
FROM permission;
