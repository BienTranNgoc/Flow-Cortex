package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlots;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class GeminiRunInsightWriterTest {

    @Test
    void verifiesSlotAtConstructionAndDelegatesToGenerateJson() {
        LlmSlots llm = mock(LlmSlots.class);
        when(llm.jsonWorstCase(GeminiRunInsightWriter.SLOT)).thenReturn(Duration.ofSeconds(30));
        LlmJsonResult expected = new LlmJsonResult.Answered("{\"headline\":\"Hi\"}", "gemini", 5, 5);
        when(llm.generateJson(GeminiRunInsightWriter.SLOT, "prompt", InsightAnswer.SCHEMA)).thenReturn(expected);

        GeminiRunInsightWriter writer = new GeminiRunInsightWriter(llm);
        verify(llm).jsonWorstCase(GeminiRunInsightWriter.SLOT);

        assertThat(writer.answer("prompt")).isSameAs(expected);
    }
}
