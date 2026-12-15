ALTER TABLE cv_job_postings
    ADD COLUMN IF NOT EXISTS embedding REAL[];
