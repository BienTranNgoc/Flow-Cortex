package com.flowcortex.chat.personal;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The text each member wrote about how they want to be answered: at most one per member, never an empty one. */
@Component("chatInstructionStore")
public class InstructionStore {

    private final JdbcTemplate jdbcTemplate;

    InstructionStore(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<String> find(UUID ownerId) {
        return jdbcTemplate.queryForList("SELECT body FROM chat_member_instructions WHERE owner_id = ?",
                String.class, ownerId).stream().findFirst();
    }

    /** Replaces the member's text; an empty one removes it. */
    public void save(UUID ownerId, String text) {
        if (text.isEmpty()) {
            jdbcTemplate.update("DELETE FROM chat_member_instructions WHERE owner_id = ?", ownerId);
            return;
        }
        jdbcTemplate.update("INSERT INTO chat_member_instructions (owner_id, body) VALUES (?, ?) "
                + "ON CONFLICT (owner_id) DO UPDATE SET body = EXCLUDED.body, updated_at = now()", ownerId, text);
    }
}
