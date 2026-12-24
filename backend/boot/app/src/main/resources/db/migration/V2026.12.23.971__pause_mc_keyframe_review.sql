-- The member approves the MC opening picture before any clip is paid for.

UPDATE workflow_step
SET config = config - 'autoApprove'
WHERE id = '9aa35334-b672-4b6c-93e8-1a4c2cc14326'
  AND name = 'approve_mc_keyframe';
