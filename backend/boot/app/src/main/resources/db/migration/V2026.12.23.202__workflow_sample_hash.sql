-- The SHA-256 of the sample as its owner previewed and confirmed it. A step's output can still be edited after the run
-- completed, so a read shows the sample only while its content has this hash; a sample without one is not shown.
-- Rollback: ALTER TABLE workflow DROP COLUMN sample_hash.
ALTER TABLE workflow
    ADD COLUMN sample_hash varchar(64);
