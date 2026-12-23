-- Auto-approve the MC keyframe review checkpoint by default so runs proceed straight to video generation.

UPDATE workflow_step
SET config = jsonb_set(COALESCE(config, '{}'::jsonb), '{autoApprove}', 'true'::jsonb, true)
WHERE id = '9aa35334-b672-4b6c-93e8-1a4c2cc14326'
  AND name = 'approve_mc_keyframe';
