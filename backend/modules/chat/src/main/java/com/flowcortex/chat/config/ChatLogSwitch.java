package com.flowcortex.chat.config;

import org.springframework.stereotype.Component;

/**
 * Whether an admin may read member conversations at all. A bean of its own, like {@link ChatMemorySwitch}, so a
 * test double can flip it at runtime in a shared context.
 */
@Component("chatLogSwitch")
public class ChatLogSwitch {

    private final ChatLogProperties properties;

    protected ChatLogSwitch(ChatLogProperties properties) {
        this.properties = properties;
    }

    public boolean enabled() {
        return properties.enabled();
    }
}
