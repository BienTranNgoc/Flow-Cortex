-- Seed the product film workflow (film-v1): three 16:9 clips, one per scene the member writes, then the join.
-- The backend writes each clip's prompt into its step when a run starts. Only sourceRevisionId is mapped,
-- because clips 2 and 3 read the output of the clip before them, which carries it.
--
-- Rollback (valid only while no run points at the workflow):
--   BEGIN;
--   DELETE FROM workflow_step WHERE workflow_id = '9aa35334-b672-4b6c-93e8-1a4c2cc14303';
--   DELETE FROM workflow WHERE id = '9aa35334-b672-4b6c-93e8-1a4c2cc14303';
--   ALTER TABLE ad_video_input DROP CONSTRAINT ck_ad_video_aspect_ratio;
--   ALTER TABLE ad_video_input ADD CONSTRAINT ck_ad_video_aspect_ratio CHECK (aspect_ratio = '9:16');
--   ALTER TABLE ad_video_input DROP CONSTRAINT ck_ad_video_template_id;
--   ALTER TABLE ad_video_input ADD CONSTRAINT ck_ad_video_template_id
--       CHECK (template_id IN ('showroom-v1', 'mc-v1'));
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.24.130';
--   COMMIT;

SET LOCAL lock_timeout = '10s';

ALTER TABLE ad_video_input
    DROP CONSTRAINT ck_ad_video_aspect_ratio,
    DROP CONSTRAINT ck_ad_video_template_id,
    ADD CONSTRAINT ck_ad_video_aspect_ratio
        CHECK (aspect_ratio = CASE WHEN template_id = 'film-v1' THEN '16:9' ELSE '9:16' END),
    ADD CONSTRAINT ck_ad_video_template_id CHECK (template_id IN ('showroom-v1', 'mc-v1', 'film-v1'));

INSERT INTO workflow (id, owner_id, name, is_shared, visibility, status, created_at, updated_at)
VALUES (
    '9aa35334-b672-4b6c-93e8-1a4c2cc14303',
    '00000000-0000-0000-0000-000000000000',
    'Ad Video Film',
    true,
    'public',
    'published',
    clock_timestamp(),
    clock_timestamp()
) ON CONFLICT (id) DO NOTHING;

INSERT INTO workflow_step (id, workflow_id, step_order, name, type, config, input_ref)
VALUES
    ('9aa35334-b672-4b6c-93e8-1a4c2cc14331',
     '9aa35334-b672-4b6c-93e8-1a4c2cc14303', 1, 'generate_film_scene1_video', 'generate_video',
     '{"profile":"vertical_ad_clip_v2","payloadFields":{"sourceRevisionId":"sourceRevisionId"},"payloadDefaults":{"durationSeconds":10,"resolution":"480p","aspectRatio":"16:9","imageUse":"reference"},"referenceImages":"all"}'::jsonb,
     NULL),
    ('9aa35334-b672-4b6c-93e8-1a4c2cc14332',
     '9aa35334-b672-4b6c-93e8-1a4c2cc14303', 2, 'generate_film_scene2_video', 'generate_video',
     '{"profile":"vertical_ad_clip_v2","payloadFields":{"sourceRevisionId":"sourceRevisionId"},"payloadDefaults":{"durationSeconds":10,"resolution":"480p","aspectRatio":"16:9","imageUse":"reference"},"referenceImages":"all"}'::jsonb,
     NULL),
    ('9aa35334-b672-4b6c-93e8-1a4c2cc14333',
     '9aa35334-b672-4b6c-93e8-1a4c2cc14303', 3, 'generate_film_scene3_video', 'generate_video',
     '{"profile":"vertical_ad_clip_v2","payloadFields":{"sourceRevisionId":"sourceRevisionId"},"payloadDefaults":{"durationSeconds":10,"resolution":"480p","aspectRatio":"16:9","imageUse":"reference"},"referenceImages":"all"}'::jsonb,
     NULL),
    ('9aa35334-b672-4b6c-93e8-1a4c2cc14334',
     '9aa35334-b672-4b6c-93e8-1a4c2cc14303', 4, 'join_film', 'concat_video',
     '{"aspectRatio":"16:9","backgroundMusic":true,"aiNote":true,"outputInputs":[{"stepOrder":1,"outputName":"clip.mp4","inputKey":"clip_1"},{"stepOrder":2,"outputName":"clip.mp4","inputKey":"clip_2"},{"stepOrder":3,"outputName":"clip.mp4","inputKey":"clip_3"}]}'::jsonb,
     NULL)
ON CONFLICT (id) DO NOTHING;
