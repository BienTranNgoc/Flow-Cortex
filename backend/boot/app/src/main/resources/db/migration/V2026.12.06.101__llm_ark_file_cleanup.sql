-- Ark Files API uploads whose delete failed or was skipped because the call was ending. The sweep deletes
-- each file from Ark and drops the row once the delete succeeded or the file's own expiry has passed.
CREATE TABLE llm_ark_file_cleanup (
    file_id    TEXT        PRIMARY KEY CHECK (length(file_id) BETWEEN 1 AND 256),
    expire_at  TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX llm_ark_file_cleanup_created_at_idx ON llm_ark_file_cleanup (created_at);
