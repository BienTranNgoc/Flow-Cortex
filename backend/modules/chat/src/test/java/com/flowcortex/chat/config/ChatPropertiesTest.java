package com.flowcortex.chat.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class ChatPropertiesTest {

    private static ChatProperties properties(String model) {
        return new ChatProperties(true, model, new ChatProperties.Quota(100, 5000, 10),
                Duration.ofSeconds(90), Duration.ofSeconds(30), 4, 8, 32, 8192, 1024);
    }

    @Test
    void modelsSplitsTrimsAndDeduplicatesInOrder() {
        ChatProperties props = properties(" gemini-3.5-flash-lite , gemini-3.8-flash, , gemini-3.5-flash-lite ");

        assertThat(props.models()).containsExactly("gemini-3.5-flash-lite", "gemini-3.8-flash");
    }

    @Test
    void commaOnlyModelListIsRejected() {
        assertThatThrownBy(() -> properties(" , , "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("flowcortex.chat.model");
    }
}
