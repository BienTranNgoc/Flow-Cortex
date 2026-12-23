package com.flowcortex.chat.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class ChatPropertiesTest {

    private static ChatProperties properties(String model) {
        return new ChatProperties(true, model, new ChatProperties.Quota(100, 5000, 10),
                Duration.ofSeconds(90), Duration.ofSeconds(30), 4, 8, 32, 8192, 1024);
    }

    @Test
    void commaOnlyModelListIsRejected() {
        assertThatThrownBy(() -> properties(" , , "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("flowcortex.chat.model");
    }
}
