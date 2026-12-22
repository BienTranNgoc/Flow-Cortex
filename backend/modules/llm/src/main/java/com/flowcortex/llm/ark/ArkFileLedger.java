package com.flowcortex.llm.ark;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The {@code llm_ark_file_cleanup} table: Ark files whose delete failed or was skipped because the call was
 * ending, waiting for the sweep. One row per file id, shared by every backend instance.
 */
public class ArkFileLedger {

    /** A file waiting for its delete; {@code expireAt} is when Ark drops it by itself. */
    public record Entry(String fileId, Instant expireAt) {
    }

    private final JdbcTemplate jdbc;

    public ArkFileLedger(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Records the file once; a second record of the same id changes nothing. */
    public void record(String fileId, Instant expireAt) {
        jdbc.update("INSERT INTO llm_ark_file_cleanup (file_id, expire_at) VALUES (?, ?) "
                + "ON CONFLICT (file_id) DO NOTHING", fileId, Timestamp.from(expireAt));
    }

    /** The {@code limit} rows recorded longest ago, oldest first. */
    public List<Entry> oldest(int limit) {
        return jdbc.query("SELECT file_id, expire_at FROM llm_ark_file_cleanup ORDER BY created_at, file_id LIMIT ?",
                (rs, row) -> new Entry(rs.getString("file_id"), rs.getTimestamp("expire_at").toInstant()), limit);
    }

    public void remove(String fileId) {
        jdbc.update("DELETE FROM llm_ark_file_cleanup WHERE file_id = ?", fileId);
    }
}
