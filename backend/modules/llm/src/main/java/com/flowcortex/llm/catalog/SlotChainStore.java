package com.flowcortex.llm.catalog;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The {@code llm_slot_chain} table: the model order an admin chose for a slot; no row means the default. */
@Component
public class SlotChainStore {

    public record Chain(List<String> models, Instant updatedAt) {
    }

    private final JdbcTemplate jdbc;

    SlotChainStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Chain> find(String slot) {
        return jdbc.query("SELECT models, updated_at FROM llm_slot_chain WHERE slot = ?",
                (rs, row) -> new Chain(List.of((String[]) rs.getArray("models").getArray()),
                        rs.getTimestamp("updated_at").toInstant()), slot).stream().findFirst();
    }

    public void save(String slot, List<String> models, Instant now) {
        jdbc.update("INSERT INTO llm_slot_chain (slot, models, updated_at) VALUES (?, ?, ?) "
                + "ON CONFLICT (slot) DO UPDATE SET models = EXCLUDED.models, updated_at = EXCLUDED.updated_at",
                slot, models.toArray(String[]::new), Timestamp.from(now));
    }

    public void clear(String slot) {
        jdbc.update("DELETE FROM llm_slot_chain WHERE slot = ?", slot);
    }
}
