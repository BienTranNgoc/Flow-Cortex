-- Rename Product Video schema objects, seeded workflow names and historical chat cards.
-- Keep provider profiles stable for stored definitions and jobs already in the queue.

SET LOCAL lock_timeout = '10s';

ALTER TABLE product_video_input RENAME TO ad_video_input;

ALTER TABLE ad_video_input RENAME CONSTRAINT ck_product_video_aspect_ratio TO ck_ad_video_aspect_ratio;
ALTER TABLE ad_video_input RENAME CONSTRAINT ck_product_video_template_id TO ck_ad_video_template_id;
ALTER TABLE ad_video_input RENAME CONSTRAINT ck_product_video_template_version TO ck_ad_video_template_version;
ALTER TABLE ad_video_input RENAME CONSTRAINT ck_product_video_voice_gender TO ck_ad_video_voice_gender;

UPDATE workflow
SET name = 'Ad Video', updated_at = clock_timestamp()
WHERE id = '9aa35334-b672-4b6c-93e8-1a4c2cc14301' AND name = 'Product Video';

UPDATE workflow
SET name = 'Ad Video MC', updated_at = clock_timestamp()
WHERE id = '9aa35334-b672-4b6c-93e8-1a4c2cc14302' AND name = 'Product Video MC';

UPDATE workflow_step
SET name = CASE name
    WHEN 'generate_product_script' THEN 'generate_ad_script'
    WHEN 'approve_product_script' THEN 'approve_ad_script'
    WHEN 'render_product_video' THEN 'render_ad_video'
    WHEN 'generate_product_video_clip' THEN 'generate_ad_video_clip'
    WHEN 'generate_product_video_clip_2' THEN 'generate_ad_video_clip_2'
    ELSE name
END
WHERE workflow_id = '9aa35334-b672-4b6c-93e8-1a4c2cc14301'
  AND name IN (
      'generate_product_script',
      'approve_product_script',
      'render_product_video',
      'generate_product_video_clip',
      'generate_product_video_clip_2'
  );

UPDATE chat_message
SET payload = jsonb_set(
    CASE
        WHEN payload ? 'productVideo'
            THEN (payload - 'productVideo') || jsonb_build_object('adVideo', payload->'productVideo')
        ELSE payload
    END,
    '{type}',
    '"ad_video"'::jsonb
)
WHERE kind = 'card'
  AND payload->>'type' = 'product_video';
