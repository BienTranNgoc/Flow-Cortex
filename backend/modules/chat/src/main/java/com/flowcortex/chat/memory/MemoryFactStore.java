package com.flowcortex.chat.memory;

import com.flowcortex.chat.memory.Verdict.Op;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What the chat remembers about each member. Every write takes the member's advisory lock before it touches
 * any {@code chat_conversation} row: {@link #lockMember} is the first statement of every transaction that
 * writes facts, and {@link #deleteOne} and {@link #deleteAll} take it themselves. Every statement is scoped by
 * the owner, so a fact of someone else looks the same as one that does not exist.
 */
@Component("chatMemoryFactStore")
public class MemoryFactStore {

    private static final RowMapper<Fact> FACT = (rs, rowNum) -> new Fact(rs.getObject("id", UUID.class),
            rs.getString("fact_key"), rs.getString("label"), rs.getString("value"),
            rs.getTimestamp("updated_at").toInstant());

    private static final String FACT_COLUMNS = "SELECT id, fact_key, label, value, updated_at FROM chat_memory_fact "
            + "WHERE owner_id = ? ORDER BY updated_at DESC, id DESC";

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactions;

    MemoryFactStore(JdbcTemplate jdbcTemplate, PlatformTransactionManager transactionManager) {
        this.jdbcTemplate = jdbcTemplate;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** A remembered fact; {@code key} is the member-unique key the model addresses it by. */
    public record Fact(UUID id, String key, String label, String value, Instant updatedAt) {
    }

    /** What {@link #apply} did; {@code droppedAtCap} counts new keys refused because the member is at the cap. */
    public record Applied(int added, int updated, int deleted, int droppedAtCap) {
    }

    /**
     * Takes the member's lock until the surrounding transaction ends. Must run inside one: outside it the lock
     * would be released with the statement.
     */
    void lockMember(UUID ownerId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("lockMember needs a surrounding transaction");
        }
        jdbcTemplate.query("SELECT pg_advisory_xact_lock(hashtextextended('chat_memory:' || ?, 0))",
                rs -> { }, ownerId.toString());
    }

    /** The owner's {@code limit} most recently updated facts. */
    public List<Fact> newest(UUID ownerId, int limit) {
        return jdbcTemplate.query(FACT_COLUMNS + " LIMIT ?", FACT, ownerId, limit);
    }

    /** Every fact of the owner, most recently updated first. */
    public List<Fact> all(UUID ownerId) {
        return jdbcTemplate.query(FACT_COLUMNS, FACT, ownerId);
    }

    /**
     * Applies the verdicts in order, inside the caller's transaction and after {@link #lockMember}. An {@code add}
     * inserts or replaces by key and is refused for a new key once the owner holds {@code cap} facts; an
     * {@code update} only changes a fact that exists, so a fact deleted meanwhile stays deleted; a {@code delete}
     * removes by key.
     */
    Applied apply(UUID ownerId, List<Verdict> verdicts, int cap) {
        int held = jdbcTemplate.queryForObject("SELECT count(*) FROM chat_memory_fact WHERE owner_id = ?",
                Integer.class, ownerId);
        int added = 0;
        int updated = 0;
        int deleted = 0;
        int dropped = 0;
        for (Verdict verdict : verdicts) {
            if (verdict.op() == Op.DELETE) {
                int removed = jdbcTemplate.update("DELETE FROM chat_memory_fact WHERE owner_id = ? AND fact_key = ?",
                        ownerId, verdict.key());
                deleted += removed;
                held -= removed;
            } else if (verdict.op() == Op.UPDATE || held >= cap) {
                if (replace(ownerId, verdict)) {
                    updated++;
                } else if (verdict.op() == Op.ADD) {
                    dropped++;
                }
            } else if (upsert(ownerId, verdict)) {
                added++;
                held++;
            } else {
                updated++;
            }
        }
        return new Applied(added, updated, deleted, dropped);
    }

    /** Deletes one of the owner's facts and moves every conversation's cursor past its messages; false when it is not theirs. */
    public boolean deleteOne(UUID ownerId, UUID id) {
        return DeadlockRetry.once(() -> transactions.execute(status -> {
            lockMember(ownerId);
            int removed = jdbcTemplate.update("DELETE FROM chat_memory_fact WHERE id = ? AND owner_id = ?", id,
                    ownerId);
            if (removed == 0) {
                status.setRollbackOnly();
                return false;
            }
            forgetThePast(ownerId);
            return true;
        }));
    }

    /** Deletes every fact of the owner and moves every conversation's cursor past its messages; returns the facts removed. */
    public int deleteAll(UUID ownerId) {
        return DeadlockRetry.once(() -> transactions.execute(status -> {
            lockMember(ownerId);
            int removed = jdbcTemplate.update("DELETE FROM chat_memory_fact WHERE owner_id = ?", ownerId);
            forgetThePast(ownerId);
            return removed;
        }));
    }

    /** Messages sent before a deletion are never learned from, and a pass in flight finds its cursor moved. */
    private void forgetThePast(UUID ownerId) {
        jdbcTemplate.update("UPDATE chat_conversation SET memory_through_seq = next_seq - 1, memory_due_at = NULL "
                + "WHERE owner_id = ?", ownerId);
    }

    private boolean replace(UUID ownerId, Verdict verdict) {
        return jdbcTemplate.update("UPDATE chat_memory_fact SET label = ?, value = ?, updated_at = now() "
                + "WHERE owner_id = ? AND fact_key = ?", verdict.label(), verdict.value(), ownerId,
                verdict.key()) == 1;
    }

    /** True when the row was inserted, false when an existing key was replaced. */
    private boolean upsert(UUID ownerId, Verdict verdict) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject("INSERT INTO chat_memory_fact "
                + "(id, owner_id, fact_key, label, value) VALUES (?, ?, ?, ?, ?) "
                + "ON CONFLICT (owner_id, fact_key) DO UPDATE SET label = EXCLUDED.label, value = EXCLUDED.value, "
                + "updated_at = now() RETURNING (xmax = 0)", Boolean.class, UUID.randomUUID(), ownerId,
                verdict.key(), verdict.label(), verdict.value()));
    }
}
