-- Seed the shared workflow that dubs a Chinese short video into Vietnamese.
-- Fixed identifiers keep the seed idempotent across local and CI databases.
--
-- Remote steps (1-3, 6, 8) receive the run's stored media; steps 3 and 8 also receive earlier
-- steps' outputs through `outputInputs`. Seeds bypass the creation validator, so every entry here
-- must already be valid: an earlier step, and an input key that is not a stored one (`media`).
-- Step 7 voices the lines the member approved at step 5, not step 6's output.

INSERT INTO workflow (id, owner_id, name, is_shared, created_at, updated_at)
VALUES (
    '6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2001',
    '00000000-0000-0000-0000-000000000000',
    'Lồng tiếng Việt',
    true,
    clock_timestamp(),
    clock_timestamp()
) ON CONFLICT (id) DO NOTHING;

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
     '6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2001', 6, 'separate_music', 'separate_audio', '{}'::jsonb, NULL),
    ('6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2017',
     '6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2001', 7, 'voice_lines', 'tts', '{}'::jsonb, '{step:5.segments}'),
    ('6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2018',
     '6b0d5d2a-3c8e-4f1a-9d7b-1e4c5a9f2001', 8, 'compose_dub', 'compose_dub',
     ('{"label":"Lồng tiếng AI","outputInputs":['
         || '{"stepOrder":6,"outputName":"accompaniment.wav","inputKey":"music"},'
         || '{"stepOrder":7,"outputName":"voice.wav","inputKey":"voice","optional":true},'
         || '{"stepOrder":7,"outputName":"voice-manifest.json","inputKey":"manifest"}]}')::jsonb,
     NULL)
ON CONFLICT (id) DO NOTHING;
