-- Seed the public workflow that dubs a Chinese short video into Vietnamese.
-- Fixed identifiers keep the seed idempotent across databases.
--
-- Remote steps (1-3, 6, 8) receive the run's stored media; steps 3 and 8 also receive earlier steps' files
-- through `outputInputs`. Seeds bypass the creation validator, so every entry here must already be valid: an
-- earlier step, a file that step records, and an input key that is not a stored one (`media`). Step 7 voices the
-- lines the member approved at step 5, not step 6's output. Step 6 names its stem, because step 8 needs that file.
--
-- A database that ran the earlier branch of this feature already holds these ids with older steps: they are
-- updated to the steps below. No row is deleted, and past runs keep their own copy of the step definition.
--
-- Rollback (valid only while no run, bookmark or review points at the workflow; it removes the workflow and
-- does not bring back older steps that this script updated):
--   BEGIN;
--   DELETE FROM workflow_step WHERE workflow_id = '6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2001';
--   DELETE FROM workflow WHERE id = '6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2001';
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.23.952';
--   COMMIT;

INSERT INTO workflow (id, owner_id, name, is_shared, visibility, status, created_at, updated_at)
VALUES (
    '6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2001',
    '00000000-0000-0000-0000-000000000000',
    'Lồng tiếng Việt',
    true,
    'public',
    'published',
    clock_timestamp(),
    clock_timestamp()
) ON CONFLICT (id) DO UPDATE SET
    name = EXCLUDED.name,
    is_shared = EXCLUDED.is_shared,
    visibility = EXCLUDED.visibility,
    status = EXCLUDED.status,
    updated_at = EXCLUDED.updated_at;

INSERT INTO workflow_step (id, workflow_id, step_order, name, type, config, input_ref)
VALUES
    ('6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2011',
     '6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2001', 1, 'check_video', 'probe',
     '{"maxDurationMs":60049,"requireAudio":true}'::jsonb, NULL),
    ('6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2012',
     '6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2001', 2, 'extract_audio', 'extract_audio', '{}'::jsonb, NULL),
    ('6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2013',
     '6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2001', 3, 'transcribe_chinese', 'transcribe',
     '{"language":"zh","outputInputs":[{"stepOrder":2,"outputName":"source-audio.wav","inputKey":"audio"}]}'::jsonb,
     NULL),
    ('6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2014',
     '6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2001', 4, 'translate_to_vietnamese', 'translate', '{}'::jsonb, NULL),
    ('6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2015',
     '6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2001', 5, 'review_lines', 'APPROVAL_CHECKPOINT', '{}'::jsonb, NULL),
    ('6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2016',
     '6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2001', 6, 'separate_music', 'separate_audio',
     '{"stems":"no_vocals"}'::jsonb, NULL),
    ('6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2017',
     '6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2001', 7, 'voice_lines', 'tts', '{}'::jsonb, '{step:5.segments}'),
    ('6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2018',
     '6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2001', 8, 'compose_dub', 'compose_sales_dub',
     ('{"label":"Lồng tiếng AI","outputInputs":['
         || '{"stepOrder":6,"outputName":"no_vocals.m4a","inputKey":"music"},'
         || '{"stepOrder":7,"outputName":"voice.wav","inputKey":"voice","optional":true},'
         || '{"stepOrder":7,"outputName":"voice-manifest.json","inputKey":"manifest"}]}')::jsonb,
     NULL)
ON CONFLICT (id) DO UPDATE SET
    step_order = EXCLUDED.step_order,
    name = EXCLUDED.name,
    type = EXCLUDED.type,
    config = EXCLUDED.config,
    input_ref = EXCLUDED.input_ref;
