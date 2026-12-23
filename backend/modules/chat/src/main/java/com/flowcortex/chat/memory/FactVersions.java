package com.flowcortex.chat.memory;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/**
 * What a fact said before each change, numbered from 1 per fact; the rows go with their fact. The numbering is
 * safe because every caller of {@link #keep} holds the member's lock.
 */
public final class FactVersions {

    /** Older versions than this many are dropped when a new one is kept. */
    static final int MAX_PER_FACT = 20;

    private static final RowMapper<Version> VERSION = (rs, rowNum) -> new Version(
            rs.getObject("fact_id", UUID.class), rs.getInt("version"),
            MemoryTopic.of(rs.getString("topic")).orElse(MemoryTopic.OTHER), rs.getString("label"),
            rs.getString("value"), rs.getString("source"), rs.getTimestamp("written_at").toInstant(),
            rs.getTimestamp("replaced_at").toInstant());

    private static final String OF_OWNER = "SELECT v.* FROM chat_memory_fact_version v "
            + "JOIN chat_memory_fact f ON f.id = v.fact_id WHERE f.owner_id = ?";

    private final JdbcTemplate jdbcTemplate;

    FactVersions(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record Version(UUID factId, int version, MemoryTopic topic, String label, String value, String source,
            Instant writtenAt, Instant replacedAt) {
    }

    /** Keeps the fact's present text as its next version, before the caller overwrites it. */
    void keep(UUID factId) {
        jdbcTemplate.update("INSERT INTO chat_memory_fact_version (fact_id, version, topic, label, value, source, "
                + "written_at) SELECT f.id, coalesce(max(v.version), 0) + 1, f.topic, f.label, f.value, f.source, "
                + "f.updated_at FROM chat_memory_fact f LEFT JOIN chat_memory_fact_version v ON v.fact_id = f.id "
                + "WHERE f.id = ? GROUP BY f.id", factId);
        jdbcTemplate.update("DELETE FROM chat_memory_fact_version WHERE fact_id = ? AND version <= "
                + "(SELECT max(version) FROM chat_memory_fact_version WHERE fact_id = ?) - ?", factId, factId,
                MAX_PER_FACT);
    }

    /** The versions of one of the owner's facts, newest first. */
    List<Version> of(UUID ownerId, UUID factId) {
        return jdbcTemplate.query(OF_OWNER + " AND f.id = ? ORDER BY v.version DESC", VERSION, ownerId, factId);
    }

    Optional<Version> one(UUID ownerId, UUID factId, int version) {
        return jdbcTemplate.query(OF_OWNER + " AND f.id = ? AND v.version = ?", VERSION, ownerId, factId, version)
                .stream().findFirst();
    }

    /** Every version of every fact of the owner by fact id, newest first. */
    Map<UUID, List<Version>> byFact(UUID ownerId) {
        return jdbcTemplate.query(OF_OWNER + " ORDER BY v.version DESC", VERSION, ownerId).stream()
                .collect(Collectors.groupingBy(Version::factId));
    }
}
