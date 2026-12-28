-- A made picture or line can be made again: what a try was made with and what the next one shall be made with.
--
-- Rollback (revert the code too):
--   BEGIN;
--   ALTER TABLE film_take DROP COLUMN made_with, DROP COLUMN asked;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.28.200';
--   COMMIT;

ALTER TABLE film_take ADD COLUMN made_with JSONB, ADD COLUMN asked JSONB;

UPDATE film_take t SET made_with = jsonb_build_object('words', l.words,
                                                      'voice', COALESCE(c.voice, f.narrator_voice))
  FROM film_line l JOIN film f ON f.id = l.film_id LEFT JOIN film_character c ON c.id = l.speaker_id
 WHERE t.item_kind = 'line' AND t.item_id = l.id;
