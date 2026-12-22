-- CV check calls per subject and day: "<capability>:<user id>" counts the member's own calls. A day ends at
-- 00:00 Asia/Ho_Chi_Minh. One conditional upsert per call keeps concurrent requests from passing a limit.
--
-- Rollback (revert the code too). Run in one transaction, including the history delete, so a later
-- roll-forward does not skip this version:
--   BEGIN;
--   DROP TABLE cv_check_quota_usage;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.03.472';
--   COMMIT;

CREATE TABLE cv_check_quota_usage (
    subject_key  varchar(80)  NOT NULL,
    day          date         NOT NULL,
    count        int          NOT NULL CHECK (count >= 0),
    PRIMARY KEY (subject_key, day)
);
