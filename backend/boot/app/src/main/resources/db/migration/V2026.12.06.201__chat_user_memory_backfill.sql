-- Moves every conversation that existed before V2026.12.06.200 to its latest message, so history from before
-- chat memory is never learned, then builds the due index. The sibling .sql.conf runs this file outside a
-- transaction: each batch below commits on its own and holds row locks on at most 1000 conversations, and
-- CREATE INDEX CONCURRENTLY does not block chat_conversation writes.
-- Safe to re-run: a batch touches only rows whose cursor is still 0 and that hold a message (next_seq > 1),
-- and a failed index build leaves an INVALID index that the DROP clears.
-- Remembering must stay off (FLOWCORTEX_CHAT_MEMORY_ENABLED unset, the default) until this migration has
-- finished: while off, every concluded turn moves its own cursor forward anyway, while on, a cursor still at 0
-- would let the first pass learn that conversation's whole history.
DO $$
DECLARE
    last_id  uuid;
    batch_to uuid;
BEGIN
    LOOP
        SELECT id INTO batch_to
        FROM (SELECT id FROM chat_conversation
              WHERE last_id IS NULL OR id > last_id
              ORDER BY id
              LIMIT 1000) batch
        ORDER BY id DESC
        LIMIT 1;
        EXIT WHEN batch_to IS NULL;

        UPDATE chat_conversation SET memory_through_seq = next_seq - 1
        WHERE (last_id IS NULL OR id > last_id) AND id <= batch_to
          AND memory_through_seq = 0 AND next_seq > 1;
        COMMIT;

        last_id := batch_to;
    END LOOP;
END $$;

DROP INDEX CONCURRENTLY IF EXISTS idx_chat_conversation_memory_due;
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_chat_conversation_memory_due ON chat_conversation (memory_due_at)
    WHERE memory_due_at IS NOT NULL;
