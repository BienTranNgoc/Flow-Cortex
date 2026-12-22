package com.flowcortex.chat.memory;

import com.flowcortex.chat.config.ChatMemoryProperties;
import com.flowcortex.chat.config.ChatMemorySwitch;
import com.flowcortex.chat.memory.PassBatch.Row;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

/**
 * The learning schedule kept on each {@code chat_conversation} row: the debounced due time, the claim lease and
 * the cursor. Every statement here touches one row, or claims rows under {@code SKIP LOCKED}, and never takes
 * the member lock, so none of them can wait for it in a cycle.
 */
@Component("chatMemoryDue")
public class MemoryDue {

    private static final RowMapper<Claimed> CLAIMED = (rs, rowNum) -> new Claimed(rs.getObject("id", UUID.class),
            rs.getObject("owner_id", UUID.class), rs.getInt("memory_through_seq"));

    private static final RowMapper<Row> ROW = (rs, rowNum) -> new Row(rs.getInt("seq"), rs.getString("role"),
            rs.getString("kind"), rs.getString("status"), rs.getString("body"), rs.getBoolean("superseded"),
            rs.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbcTemplate;
    private final ChatMemorySwitch memorySwitch;
    private final ChatMemoryProperties properties;

    MemoryDue(JdbcTemplate jdbcTemplate, ChatMemorySwitch memorySwitch, ChatMemoryProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.memorySwitch = memorySwitch;
        this.properties = properties;
    }

    /** A conversation a pass has leased: its owner and the cursor the pass starts from. */
    record Claimed(UUID id, UUID ownerId, int throughSeq) {
    }

    /**
     * An ended turn: marks the conversation due while remembering is on, or moves its cursor past while it is off
     * for everyone or for the conversation's owner.
     */
    public void turnEnded(UUID conversationId, String status, Instant now) {
        DueRule.Action action = DueRule.onTurnEnded(memorySwitch.enabled() && !ownerOptedOut(conversationId), status);
        if (action == DueRule.Action.MARK_DUE) {
            markDue(conversationId, now);
        } else if (action == DueRule.Action.SKIP_PAST) {
            jdbcTemplate.update("UPDATE chat_conversation SET memory_through_seq = "
                    + "GREATEST(memory_through_seq, next_seq - 1) WHERE id = ?", conversationId);
        }
    }

    private boolean ownerOptedOut(UUID conversationId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject("SELECT EXISTS (SELECT 1 FROM chat_conversation c "
                + "JOIN chat_memory_setting s ON s.owner_id = c.owner_id AND NOT s.enabled WHERE c.id = ?)",
                Boolean.class, conversationId));
    }

    /** Sets the due time to {@code now + debounce} unless one is already set: the first ended turn fixes it. */
    public void markDue(UUID conversationId, Instant now) {
        jdbcTemplate.update("UPDATE chat_conversation SET memory_due_at = COALESCE(memory_due_at, ?) WHERE id = ?",
                Timestamp.from(now.plus(properties.debounce())), conversationId);
    }

    /**
     * Leases up to {@code limit} conversations that are due and not leased, oldest due first. Rows another caller
     * has locked are skipped, so two callers never take the same row. A conversation of a member who switched
     * remembering off is never leased, even when a turn that ended meanwhile marked it due.
     */
    List<Claimed> claim(Instant now, int limit) {
        Timestamp at = Timestamp.from(now);
        return jdbcTemplate.query("UPDATE chat_conversation SET memory_lease_until = ? WHERE id IN ("
                + "SELECT c.id FROM chat_conversation c WHERE c.memory_due_at <= ? "
                + "AND (c.memory_lease_until IS NULL OR c.memory_lease_until < ?) "
                + "AND NOT EXISTS (SELECT 1 FROM chat_memory_setting s WHERE s.owner_id = c.owner_id AND NOT s.enabled) "
                + "ORDER BY c.memory_due_at LIMIT ? FOR UPDATE SKIP LOCKED) RETURNING id, owner_id, memory_through_seq",
                CLAIMED, Timestamp.from(now.plus(properties.lease())), at, at, limit);
    }

    /** The conversation's rows after {@code cursor}, oldest first. */
    List<Row> rowsAfter(UUID conversationId, int cursor) {
        return jdbcTemplate.query("SELECT seq, role, kind, status, body, superseded_at IS NOT NULL AS superseded, "
                + "created_at FROM chat_message "
                + "WHERE conversation_id = ? AND seq > ? ORDER BY seq", ROW, conversationId, cursor);
    }

    /** The conversation's cursor, or null when it is gone. */
    Integer cursorOf(UUID conversationId) {
        return jdbcTemplate.query("SELECT memory_through_seq FROM chat_conversation WHERE id = ?",
                rs -> rs.next() ? rs.getInt(1) : null, conversationId);
    }

    /**
     * Moves the cursor from {@code from} to {@code through}, frees the lease and sets the next due time: now when
     * the batch was cut, else a debounce away when an answer ended after {@code through}, else none. Returns 0
     * when the cursor is no longer at {@code from} or the conversation is gone.
     */
    int finish(UUID conversationId, int from, int through, boolean cut, Instant now) {
        Timestamp at = Timestamp.from(now);
        return jdbcTemplate.update("UPDATE chat_conversation SET memory_through_seq = ?, memory_lease_until = NULL, "
                + "memory_due_at = CASE WHEN ?::boolean THEN ?::timestamptz "
                + "WHEN EXISTS (SELECT 1 FROM chat_message m WHERE m.conversation_id = chat_conversation.id "
                + "AND m.seq > ? AND m.role = 'assistant' AND m.status IN ('done', 'stopped')) THEN ?::timestamptz "
                + "ELSE NULL END WHERE id = ? AND memory_through_seq = ?",
                through, cut, at, through, Timestamp.from(now.plus(properties.debounce())), conversationId, from);
    }

    /** A pass that learned nothing: clears the due time and the lease and leaves the cursor, while it still is at {@code from}. */
    void clear(UUID conversationId, int from) {
        jdbcTemplate.update("UPDATE chat_conversation SET memory_due_at = NULL, memory_lease_until = NULL "
                + "WHERE id = ? AND memory_through_seq = ?", conversationId, from);
    }

    /** Frees the lease of a conversation whose pass could not be queued, so the next poll takes it again. */
    void releaseLease(UUID conversationId) {
        jdbcTemplate.update("UPDATE chat_conversation SET memory_lease_until = NULL WHERE id = ?", conversationId);
    }
}
