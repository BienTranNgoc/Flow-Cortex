package com.flowcortex.app.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.chat.api.MemberMemory;
import com.flowcortex.chat.api.RememberedFact;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@ChatIt
class MemberMemoryIT extends ChatItSupport {

    @Autowired
    private MemberMemory memberMemory;

    @Autowired
    private ChatTestConfig.SwitchableMemorySwitch memorySwitch;

    private UUID ownerId;

    @BeforeEach
    void initOwner() {
        ownerId = UUID.randomUUID();
        memorySwitch.enabled(true);
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM chat_memory_fact WHERE owner_id = ?", ownerId);
        memorySwitch.enabled(false);
    }

    @Test
    void readsFactsOrderedNewestFirstAndRendersPromptBlockWithoutConversation() {
        Instant older = Instant.parse("2026-12-10T00:00:00Z");
        Instant newer = Instant.parse("2026-12-11T00:00:00Z");
        UUID olderId = UUID.randomUUID();
        UUID newerId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO chat_memory_fact (id, owner_id, fact_key, label, value, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
                olderId, ownerId, "brand", "Brand", "Nodi Studio", Timestamp.from(older));
        jdbcTemplate.update(
                "INSERT INTO chat_memory_fact (id, owner_id, fact_key, label, value, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
                newerId, ownerId, "style", "Tone", "Direct", Timestamp.from(newer));

        List<RememberedFact> facts = memberMemory.facts(ownerId);
        assertThat(facts).extracting(RememberedFact::id).containsExactly(newerId, olderId);
        assertThat(facts).extracting(RememberedFact::key).containsExactly("style", "brand");

        String block = memberMemory.promptBlock(ownerId);
        assertThat(block).contains("<<<FACTS>>>")
                .contains("- Tone: Direct")
                .contains("- Brand: Nodi Studio")
                .contains("<<<END>>>")
                .doesNotContain("- Stage:");
    }

    @Test
    void returnsEmptyFactsAndEmptyPromptBlockWhenMemorySwitchIsOff() {
        jdbcTemplate.update(
                "INSERT INTO chat_memory_fact (id, owner_id, fact_key, label, value, updated_at) VALUES (?, ?, ?, ?, ?, now())",
                UUID.randomUUID(), ownerId, "brand", "Brand", "Hidden");
        memorySwitch.enabled(false);

        assertThat(memberMemory.facts(ownerId)).isEmpty();
        assertThat(memberMemory.promptBlock(ownerId)).isEmpty();
    }
}
