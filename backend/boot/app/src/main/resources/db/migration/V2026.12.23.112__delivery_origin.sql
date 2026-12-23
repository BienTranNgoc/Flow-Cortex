-- Lets a new run of the same steps know what an earlier run already sent, and lets a schedule pause for a delivery
-- step that cannot send.
--
-- run_step.origin_step_id: the first step this one does over again, the same for every later copy; NULL for a step
-- that repeats nothing. No foreign key, like workflow_delivery.run_step_id: the origin outlives a deleted run.
-- workflow_delivery.origin_step_id: that step, or the row's own step when it repeats nothing.
-- repeat_confirmed_at: when the member agreed to send again what was sent before that moment; NULL = never asked.
-- batch_run_row.retry_of_run_id: the run of the failed row this row retries; no foreign key for the same reason.
--
-- Additive: the previous image ignores the columns, and it never writes workflow_delivery, which ships in the same
-- release (110). A schedule already paused as deliveryNotReady shows there as paused with no known reason.
-- Rollback (revert the code too). Run in one transaction, including the history delete:
--   BEGIN;
--   UPDATE workflow_schedule SET pause_reason = NULL WHERE pause_reason = 'deliveryNotReady';
--   ALTER TABLE workflow_schedule DROP CONSTRAINT ck_workflow_schedule_pause_reason;
--   ALTER TABLE workflow_schedule ADD CONSTRAINT ck_workflow_schedule_pause_reason CHECK (
--       pause_reason IS NULL
--       OR (status = 'paused' AND pause_reason IN
--           ('workflowUnavailable', 'workflowIncomplete', 'textInputOnly', 'connectorNotOwned', 'ruleInvalid')));
--   ALTER TABLE batch_run_row DROP COLUMN retry_of_run_id;
--   ALTER TABLE batch_run DROP COLUMN repeat_confirmed_at;
--   ALTER TABLE workflow_run DROP COLUMN repeat_confirmed_at;
--   ALTER TABLE workflow_delivery DROP COLUMN origin_step_id;
--   ALTER TABLE run_step DROP COLUMN origin_step_id;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.23.112';
--   COMMIT;

ALTER TABLE run_step ADD COLUMN origin_step_id uuid;

ALTER TABLE workflow_delivery ADD COLUMN origin_step_id uuid;
UPDATE workflow_delivery SET origin_step_id = run_step_id;
ALTER TABLE workflow_delivery ALTER COLUMN origin_step_id SET NOT NULL;
CREATE INDEX idx_workflow_delivery_origin ON workflow_delivery (origin_step_id);

ALTER TABLE workflow_run ADD COLUMN repeat_confirmed_at timestamptz;
ALTER TABLE batch_run ADD COLUMN repeat_confirmed_at timestamptz;
ALTER TABLE batch_run_row ADD COLUMN retry_of_run_id uuid;

ALTER TABLE workflow_schedule DROP CONSTRAINT ck_workflow_schedule_pause_reason;
ALTER TABLE workflow_schedule ADD CONSTRAINT ck_workflow_schedule_pause_reason CHECK (
    pause_reason IS NULL
    OR (status = 'paused' AND pause_reason IN
        ('workflowUnavailable', 'workflowIncomplete', 'textInputOnly', 'connectorNotOwned', 'deliveryNotReady',
         'ruleInvalid')));
