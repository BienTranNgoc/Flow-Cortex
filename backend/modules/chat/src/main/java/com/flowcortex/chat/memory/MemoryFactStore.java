package com.flowcortex.chat.memory;

import com.flowcortex.chat.memory.FactVersions.Version;
import com.flowcortex.chat.memory.Verdict.Op;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What the chat remembers about each member, and whether the member lets it. Every write takes the member's
 * advisory lock before it touches any {@code chat_conversation} row: {@link #lockMember} is the first statement of
 * every transaction that writes facts, and the public writers here take it themselves. A fact's text is only ever
 * overwritten after it was kept as a version. Every statement is scoped by the owner, so a fact of someone else
 * looks the same as one that does not exist.
 */
@Component("chatMemoryFactStore")
public class MemoryFactStore {

    /** Who wrote a fact's current text: a learning pass, or the member by editing or restoring it. */
    public static final String LEARNED = "learned";
    public static final String BY_MEMBER = "member";

    private static final RowMapper<Fact> FACT = (rs, rowNum) -> new Fact(rs.getObject("id", UUID.class),
            rs.getString("fact_key"), rs.getString("label"), rs.getString("value"),
            rs.getTimestamp("updated_at").toInstant(),
            MemoryTopic.of(rs.getString("topic")).orElse(MemoryTopic.OTHER), rs.getString("source"));

    private static final String SELECT = "SELECT id, fact_key, label, value, updated_at, topic, source "
            + "FROM chat_memory_fact WHERE owner_id = ?";
    private static final String NEWEST_FIRST = SELECT + " ORDER BY updated_at DESC, id DESC";

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactions;
    private final FactVersions versions;

    MemoryFactStore(JdbcTemplate jdbcTemplate, PlatformTransactionManager transactionManager) {
        this.jdbcTemplate = jdbcTemplate;
        this.transactions = new TransactionTemplate(transactionManager);
        this.versions = new FactVersions(jdbcTemplate);
    }

    /** A remembered fact; {@code key} is the member-unique key the model addresses it by. */
    public record Fact(UUID id, String key, String label, String value, Instant updatedAt, MemoryTopic topic,
            String source) {

        /** A learned fact without a topic, as every fact was before topics existed. */
        public Fact(UUID id, String key, String label, String value, Instant updatedAt) {
            this(id, key, label, value, updatedAt, MemoryTopic.OTHER, LEARNED);
        }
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
        return jdbcTemplate.query(NEWEST_FIRST + " LIMIT ?", FACT, ownerId, limit);
    }

    /** Every fact of the owner, most recently updated first. */
    public List<Fact> all(UUID ownerId) {
        return jdbcTemplate.query(NEWEST_FIRST, FACT, ownerId);
    }

    /** The earlier versions of a fact, newest first; empty when the fact is not the owner's. */
    public Optional<List<Version>> versions(UUID ownerId, UUID id) {
        return find(ownerId, id).map(fact -> versions.of(ownerId, id));
    }

    /** The earlier versions of all the owner's facts by fact id, newest first; a fact without any has no entry. */
    public Map<UUID, List<Version>> versionsByFact(UUID ownerId) {
        return versions.byFact(ownerId);
    }

    /** Whether the member switched remembering off for themselves. */
    public boolean optedOut(UUID ownerId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject("SELECT EXISTS (SELECT 1 FROM chat_memory_setting "
                + "WHERE owner_id = ? AND NOT enabled)", Boolean.class, ownerId));
    }

    /**
     * Switches remembering on or off for the member and keeps their facts. A change also moves every
     * conversation's cursor past its messages: switching off ends a pass in flight, and what was said while it
     * was off is never learned later.
     */
    public void setRemembering(UUID ownerId, boolean enabled) {
        DeadlockRetry.once(() -> transactions.execute(status -> {
            lockMember(ownerId);
            if (optedOut(ownerId) == enabled) {
                jdbcTemplate.update("INSERT INTO chat_memory_setting (owner_id, enabled) VALUES (?, ?) "
                        + "ON CONFLICT (owner_id) DO UPDATE SET enabled = EXCLUDED.enabled, updated_at = now()",
                        ownerId, enabled);
                forgetThePast(ownerId);
            }
            return null;
        }));
    }

    /**
     * Applies the verdicts in order, inside the caller's transaction and after {@link #lockMember}. An {@code add}
     * inserts or replaces by key and is refused for a new key once the owner holds {@code cap} facts; an
     * {@code update} only changes a fact that exists, so a fact deleted meanwhile stays deleted; a {@code delete}
     * removes by key. {@code known} is what the model was shown and {@code oldest} when the first message it read
     * was written: a fact the member rewrote after either is left as it is. A verdict that repeats the member's own
     * text changes nothing, so the fact stays theirs. A topic is only filled in, never moved.
     */
    Applied apply(UUID ownerId, List<Verdict> verdicts, List<Fact> known, Instant oldest, int cap) {
        Map<String, Fact> held = new HashMap<>();
        all(ownerId).forEach(fact -> held.put(fact.key(), fact));
        Map<UUID, Instant> edits = lastEdits(ownerId);
        int added = 0;
        int updated = 0;
        int deleted = 0;
        int dropped = 0;
        for (Verdict verdict : verdicts) {
            Fact now = held.get(verdict.key());
            if (now == null) {
                if (verdict.op() == Op.ADD && held.size() < cap) {
                    held.put(verdict.key(), insert(ownerId, verdict));
                    added++;
                } else if (verdict.op() == Op.ADD) {
                    dropped++;
                }
            } else if (rewrittenSince(now, known)
                    || edits.containsKey(now.id()) && !oldest.isAfter(edits.get(now.id()))) {
                continue;
            } else if (verdict.op() == Op.DELETE) {
                deleted += jdbcTemplate.update("DELETE FROM chat_memory_fact WHERE id = ?", now.id());
                held.remove(verdict.key());
            } else {
                MemoryTopic topic = now.topic() == MemoryTopic.OTHER && verdict.topic() != null ? verdict.topic()
                        : now.topic();
                if (BY_MEMBER.equals(now.source()) && says(now, topic, verdict.label(), verdict.value())) {
                    continue;
                }
                held.put(verdict.key(), overwrite(now, topic, verdict.label(), verdict.value(), LEARNED));
                updated++;
            }
        }
        return new Applied(added, updated, deleted, dropped);
    }

    private static boolean says(Fact fact, MemoryTopic topic, String label, String value) {
        return fact.topic() == topic && fact.label().equals(label) && fact.value().equals(value);
    }

    /**
     * When the member last edited or restored each of the owner's facts, by fact id; a fact they never touched has
     * no entry. An edit a pass has since replaced still counts, read from the version that keeps it.
     * shortcut: an edit older than the kept versions is not found, store the time on the fact if that limit drops.
     */
    Map<UUID, Instant> lastEdits(UUID ownerId) {
        Map<UUID, Instant> edits = new HashMap<>();
        jdbcTemplate.query("SELECT f.id, greatest(max(CASE WHEN f.source = 'member' THEN f.updated_at END), "
                + "max(CASE WHEN v.source = 'member' THEN v.written_at END)) AS edited_at FROM chat_memory_fact f "
                + "LEFT JOIN chat_memory_fact_version v ON v.fact_id = f.id "
                + "WHERE f.owner_id = ? AND 'member' IN (f.source, v.source) GROUP BY f.id",
                (RowCallbackHandler) rs -> edits.put(rs.getObject("id", UUID.class),
                        rs.getTimestamp("edited_at").toInstant()), ownerId);
        return edits;
    }

    private static boolean rewrittenSince(Fact now, List<Fact> known) {
        return BY_MEMBER.equals(now.source()) && known.stream()
                .noneMatch(fact -> fact.id().equals(now.id()) && fact.updatedAt().equals(now.updatedAt()));
    }

    /** Stores the member's own wording of a fact; empty when the fact is not theirs. */
    public Optional<Fact> edit(UUID ownerId, UUID id, FactEdit edit) {
        return DeadlockRetry.once(() -> transactions.execute(status -> {
            lockMember(ownerId);
            return find(ownerId, id).flatMap(now -> {
                overwrite(now, edit.topic(), edit.label(), edit.value(), BY_MEMBER);
                return find(ownerId, id);
            });
        }));
    }

    /** Brings back what a fact said in an earlier version; empty when the fact or the version is not there. */
    public Optional<Fact> restore(UUID ownerId, UUID id, int version) {
        return DeadlockRetry.once(() -> transactions.execute(status -> {
            lockMember(ownerId);
            return versions.one(ownerId, id, version).flatMap(earlier -> find(ownerId, id).flatMap(now -> {
                overwrite(now, earlier.topic(), earlier.label(), earlier.value(), BY_MEMBER);
                return find(ownerId, id);
            }));
        }));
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

    /** Messages sent before now are never learned from, and a pass in flight finds its cursor moved. */
    private void forgetThePast(UUID ownerId) {
        jdbcTemplate.update("UPDATE chat_conversation SET memory_through_seq = next_seq - 1, memory_due_at = NULL "
                + "WHERE owner_id = ?", ownerId);
    }

    private Optional<Fact> find(UUID ownerId, UUID id) {
        return jdbcTemplate.query(SELECT + " AND id = ?", FACT, ownerId, id).stream().findFirst();
    }

    /** Writes the new text over {@code now}, whose old text becomes a version unless nothing in it changes. */
    private Fact overwrite(Fact now, MemoryTopic topic, String label, String value, String source) {
        if (!says(now, topic, label, value)) {
            versions.keep(now.id());
        }
        jdbcTemplate.update("UPDATE chat_memory_fact SET topic = ?, label = ?, value = ?, source = ?, "
                + "updated_at = now() WHERE id = ?", topic.wire(), label, value, source, now.id());
        return new Fact(now.id(), now.key(), label, value, now.updatedAt(), topic, source);
    }

    private Fact insert(UUID ownerId, Verdict verdict) {
        MemoryTopic topic = verdict.topic() == null ? MemoryTopic.OTHER : verdict.topic();
        Fact fact = new Fact(UUID.randomUUID(), verdict.key(), verdict.label(), verdict.value(), Instant.EPOCH, topic,
                LEARNED);
        jdbcTemplate.update("INSERT INTO chat_memory_fact (id, owner_id, fact_key, label, value, topic, source) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)", fact.id(), ownerId, fact.key(), fact.label(), fact.value(),
                topic.wire(), LEARNED);
        return fact;
    }
}
