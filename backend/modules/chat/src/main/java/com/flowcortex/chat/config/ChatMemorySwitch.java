package com.flowcortex.chat.config;

import org.springframework.stereotype.Component;

/**
 * Whether the chat remembers what members say. Every reader asks this bean rather than the properties
 * record, so a test double can flip it at runtime in a shared context.
 */
@Component("chatMemorySwitch")
public class ChatMemorySwitch {

    private final ChatMemoryProperties properties;

    protected ChatMemorySwitch(ChatMemoryProperties properties) {
        this.properties = properties;
    }

    public boolean enabled() {
        return properties.enabled();
    }
}
