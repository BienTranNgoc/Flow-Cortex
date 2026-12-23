-- One recorded read of a member's conversation. A page of the conversation is served only under a row here, and the
-- application writes a row only after the audit row of the same read. Rows end after an hour and are then removed.
CREATE TABLE chat_log_read (
    id              uuid        PRIMARY KEY,
    reader_id       uuid        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    conversation_id uuid        NOT NULL REFERENCES chat_conversation (id) ON DELETE CASCADE,
    opened_at       timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX ix_chat_log_read_opened_at ON chat_log_read (opened_at);
CREATE INDEX ix_chat_log_read_reader ON chat_log_read (reader_id);
CREATE INDEX ix_chat_log_read_conversation ON chat_log_read (conversation_id);
