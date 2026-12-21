-- Every stored job vector records the model that made it, so vectors of two models are never compared. Existing
-- vectors came from Gemini and are tagged so; rows without a vector stay untagged. No posting is deleted and no
-- vector changes. The job-feed sync is made due now, so the first sync after deployment re-embeds postings whose
-- model differs from the configured one (a no-op on a fresh database, where the schedule row does not exist yet).
--
-- Rollback (revert the code too), in one transaction; the history delete lets a later roll-forward run this version:
--   BEGIN;
--   ALTER TABLE cv_job_postings DROP COLUMN embedding_model;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.22.200';
--   COMMIT;
ALTER TABLE cv_job_postings
    ADD COLUMN IF NOT EXISTS embedding_model VARCHAR(64);

UPDATE cv_job_postings SET embedding_model = 'gemini-embedding-001'
WHERE embedding IS NOT NULL AND embedding_model IS NULL;

UPDATE scheduled_job SET next_run_at = now() WHERE name = 'cvcheck.job-feed-sync';
