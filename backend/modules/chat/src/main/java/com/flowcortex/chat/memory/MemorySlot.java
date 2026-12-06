package com.flowcortex.chat.memory;

import com.flowcortex.chat.config.ChatMemoryProperties;
import com.flowcortex.llm.api.LlmSlots;
import java.time.Duration;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The slot the learning call uses. A pass's lease must outlast the slot's worst case with room to spare, or
 * another instance would claim a conversation whose pass is still waiting for the model.
 */
final class MemorySlot {

    static final String NAME = "chat-memory";

    private MemorySlot() {
    }

    static void check(Duration lease, Duration worstCase) {
        if (lease.compareTo(worstCase.multipliedBy(2)) < 0) {
            throw new IllegalStateException("flowcortex.chat.memory.lease is " + lease + " but slot '" + NAME
                    + "' can take " + worstCase + "; the lease must be at least twice that");
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class Check {

        /** Stops boot when the slot is missing (the slots port throws) or the lease is under twice its worst case. */
        @Bean
        InitializingBean chatMemorySlotFits(LlmSlots llm, ChatMemoryProperties properties) {
            return () -> MemorySlot.check(properties.lease(), llm.jsonWorstCase(NAME));
        }
    }
}
