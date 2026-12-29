-- Film studio: the text of a card, a scene that shows a drawn picture with a few words instead of a clip.
--
-- A server that does not know this column reads a card as a scene to be shot and pays a clip for it. This version only
-- reads cards and nothing writes one yet, so it may run beside an older one. The version that writes them must not
-- start before this one runs on every server.
--
-- Rollback (revert the code too), also to go back to an older server alone: only while this gives nothing.
--   SELECT DISTINCT film_id FROM film_scene WHERE card_text IS NOT NULL;
-- Then:
--   BEGIN;
--   ALTER TABLE film_scene DROP COLUMN card_text;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.28.950';
--   COMMIT;

-- Null for a cast scene, as every scene stored before is. A card always has words.
ALTER TABLE film_scene
    ADD COLUMN card_text VARCHAR(60) CHECK (btrim(card_text) <> '');
