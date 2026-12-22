-- Finds the original of the copies made before the column existed. A copy keeps its original's start and finish times
-- to the microsecond, so a step of the same place in an earlier run of the same workflow and owner with both times
-- equal is its original. Only the step types that start other runs or items need the link: any other copy still holds
-- what it read. Of several matches the latest is taken, itself a copy when a retry was retried.
--
-- Runs again without changing anything. Rollback: none needed, the column goes with V2026.12.23.205.

UPDATE run_step copied
SET reused_from_step_id = matched.original_id
FROM (
    SELECT DISTINCT ON (step.id) step.id AS copy_id, original.id AS original_id
    FROM run_step step
    JOIN workflow_run run ON run.id = step.run_id
    JOIN workflow_run earlier ON earlier.workflow_id = run.workflow_id AND earlier.owner_id = run.owner_id
        AND earlier.started_at < run.started_at
    JOIN run_step original ON original.run_id = earlier.id AND original.step_order = step.step_order
        AND original.type = step.type AND original.parent_step_id IS NULL
        AND original.started_at = step.started_at AND original.finished_at = step.finished_at
    WHERE step.type IN ('workflow.call', 'iterate') AND step.status = 'completed' AND step.parent_step_id IS NULL
        AND step.reused_from_step_id IS NULL AND step.started_at < run.started_at
    ORDER BY step.id, earlier.started_at DESC
) matched
WHERE copied.id = matched.copy_id;
