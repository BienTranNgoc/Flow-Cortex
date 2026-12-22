package com.flowcortex.support.assistant;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.llm.api.LlmTimeouts;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.InitializingBean;

class AssistantSlotTest {

    @Test
    void aWorstCaseWithinTheAnswerTimeoutPasses() {
        assertThatCode(() -> AssistantSlot.check(Duration.ofSeconds(18), Duration.ofSeconds(20)))
                .doesNotThrowAnyException();
    }

    @Test
    void aWorstCaseEqualToTheAnswerTimeoutPasses() {
        assertThatCode(() -> AssistantSlot.check(Duration.ofSeconds(20), Duration.ofSeconds(20)))
                .doesNotThrowAnyException();
    }

    @Test
    void aWorstCaseOverTheAnswerTimeoutFailsNamingTheSlotAndBothDurations() {
        assertThatThrownBy(() -> AssistantSlot.check(Duration.ofSeconds(30), Duration.ofSeconds(20)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("support-assistant")
                .hasMessageContaining("PT30S")
                .hasMessageContaining("PT20S");
    }

    @Test
    void checkBeanValidatesSlotAgainstAnswerTimeout() throws Exception {
        LlmSlots slots = mock(LlmSlots.class);
        when(slots.jsonWorstCase(AssistantSlot.NAME)).thenReturn(Duration.ofSeconds(10));
        InitializingBean bean = new AssistantSlot.Check().assistantSlotFits(slots,
                (LlmTimeouts) () -> Duration.ofSeconds(20));

        assertThatCode(bean::afterPropertiesSet).doesNotThrowAnyException();
    }
}
