-- Additive: the columns and indexes the schedule tick needs. pause_reason says why the system paused a
-- schedule (null for an active one and for a member's own pause); the due index serves the tick's scan;
-- the unique slot index lets one scheduled fire exist per (schedule, slot); the starting index serves the
-- stuck-fire sweep.
--
-- Runs before the deploy that reads it; older code never reads the column or the indexes, and no scheduled
-- fire exists yet, so the unique index cannot be violated by existing rows.
-- Rollback: deploy the previous image first (it never writes pause_reason), then
--   DROP INDEX idx_workflow_schedule_fire_starting, uq_workflow_schedule_fire_slot, idx_workflow_schedule_due;
--   ALTER TABLE workflow_schedule DROP CONSTRAINT ck_workflow_schedule_pause_reason;
--   ALTER TABLE workflow_schedule DROP COLUMN pause_reason;
ALTER TABLE workflow_schedule ADD COLUMN pause_reason varchar(32);

ALTER TABLE workflow_schedule ADD CONSTRAINT ck_workflow_schedule_pause_reason CHECK (
    pause_reason IS NULL
    OR (status = 'paused' AND pause_reason IN
        ('workflowUnavailable', 'workflowIncomplete', 'textInputOnly', 'connectorNotOwned', 'ruleInvalid')));

CREATE INDEX idx_workflow_schedule_due ON workflow_schedule (next_run_at, id) WHERE status = 'active';

-- Rows of a deleted schedule have schedule_id NULL and are exempt (NULLs are distinct).
CREATE UNIQUE INDEX uq_workflow_schedule_fire_slot ON workflow_schedule_fire (schedule_id, scheduled_at)
    WHERE trigger = 'scheduled';

CREATE INDEX idx_workflow_schedule_fire_starting ON workflow_schedule_fire (created_at)
    WHERE trigger = 'scheduled' AND status = 'starting';
