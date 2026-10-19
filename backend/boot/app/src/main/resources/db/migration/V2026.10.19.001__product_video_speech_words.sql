-- Pass the voice-over's word timings (words.json from the speech step) to the Product Video render
-- as an optional input, so the render can burn subtitles. The mapping is optional: a speech step
-- from an older provider worker produces no words.json and the render runs without subtitles. Runs
-- started before this migration keep their snapshotted run_step.config and render without subtitles.
--
-- Deploy order: the media `worker` image ships with or before the provider workers (an older media
-- worker rejects the unknown speech_words input), then the backend, which applies this migration.
--
-- Rollback: reverting the code alone is not enough (the older resolver ignores "optional" and fails
-- a render without words.json; the older render rejects speech_words). Deploy the older images AND run:
--   UPDATE workflow_step SET config = jsonb_set(config, '{outputInputs}', COALESCE((SELECT jsonb_agg(e)
--     FROM jsonb_array_elements(config->'outputInputs') e WHERE e->>'inputKey' <> 'speech_words'),
--     '[]'::jsonb))
--   WHERE workflow_id = '9aa35334-b672-4b6c-93e8-1a4c2cc14301' AND step_order = 7;
-- Runs started in between still carry speech_words in run_step.config, fail at render on the older
-- image, and are refunded through the normal failure path.

UPDATE workflow_step
SET config = jsonb_set(config, '{outputInputs}', config->'outputInputs'
        || '[{"stepOrder":4,"outputName":"words.json","inputKey":"speech_words","optional":true}]'::jsonb)
WHERE workflow_id = '9aa35334-b672-4b6c-93e8-1a4c2cc14301'
  AND step_order = 7
  AND jsonb_typeof(config->'outputInputs') = 'array'
  AND NOT config->'outputInputs' @> '[{"inputKey":"speech_words"}]'::jsonb;
