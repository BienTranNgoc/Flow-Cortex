-- Film studio: how often each member asked the film assistant and what the answers cost the company, by day.
--
-- An older server does not know this table and goes on as before.
--
-- Rollback (revert the code too; the daily numbers are lost):
--   BEGIN;
--   DROP TABLE film_assistant_usage;
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.28.970';
--   COMMIT;

-- asks counts the questions of that day, in Vietnam, and is the member's daily limit. A question is counted before a
-- model is asked, so one without an answer is counted too. The tokens are added when a model answers; credits is their
-- price at that moment, and stays 0 for tokens without a known price. It names no film and holds no word.
CREATE TABLE film_assistant_usage (
    owner_id      UUID           NOT NULL,
    day           DATE           NOT NULL,
    asks          INT            NOT NULL,
    input_tokens  BIGINT         NOT NULL DEFAULT 0,
    output_tokens BIGINT         NOT NULL DEFAULT 0,
    credits       NUMERIC(18, 6) NOT NULL DEFAULT 0,
    PRIMARY KEY (owner_id, day)
);
