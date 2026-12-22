ALTER TABLE cv_job_postings
    ADD COLUMN IF NOT EXISTS role_key VARCHAR(200) NOT NULL DEFAULT '';

-- The same posting can match several roles, so a role_key is part of the identity: the upsert must not move
-- a posting from one role to another.
ALTER TABLE cv_job_postings DROP CONSTRAINT cv_job_postings_source_external_id_key;
ALTER TABLE cv_job_postings
    ADD CONSTRAINT cv_job_postings_source_external_id_role_key_key UNIQUE (source, external_id, role_key);

CREATE INDEX IF NOT EXISTS idx_cv_job_postings_role_key_synced
    ON cv_job_postings (role_key, synced_at DESC);

DELETE FROM cv_job_postings WHERE source IN ('Remotive', 'Arbeitnow');
