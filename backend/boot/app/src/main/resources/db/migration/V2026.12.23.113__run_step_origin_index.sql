-- The copies of one step, found by the step they repeat. Built CONCURRENTLY so run_step writes are not blocked; Flyway
-- runs a script made only of CONCURRENTLY statements outside a transaction, so keep this file to those statements.
-- A build that fails leaves an INVALID index; the DROP ... IF EXISTS line clears it so the migration can be retried.
-- Rollback: DROP INDEX CONCURRENTLY run_step_origin_step;
--   then DELETE FROM flyway_schema_history WHERE version = '2026.12.23.113';

DROP INDEX CONCURRENTLY IF EXISTS run_step_origin_step;
CREATE INDEX CONCURRENTLY run_step_origin_step ON run_step (origin_step_id)
    WHERE origin_step_id IS NOT NULL;
