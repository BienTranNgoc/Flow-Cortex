-- Set when the member edited this message or an earlier one: the row is kept but leaves the thread, the prompt,
-- search, previews and what the chat learns from. NULL for every live message.
-- Rolling back means a forward migration dropping the column; replaced messages then show again in their thread.
ALTER TABLE chat_message ADD COLUMN superseded_at timestamptz;
