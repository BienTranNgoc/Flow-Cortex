package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.workflow.application.QaQuestionGenerator.QaPrompt;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GeminiQaQuestionGeneratorTest {

    private LlmSlots llm;
    private GeminiQaQuestionGenerator generator;

    @BeforeEach
    void setUp() {
        llm = mock(LlmSlots.class);
        when(llm.jsonWorstCase(GeminiQaQuestionGenerator.SLOT)).thenReturn(Duration.ofSeconds(30));
        generator = new GeminiQaQuestionGenerator(llm);
    }

    @Test
    void verifiesSlotAtConstructionAndHandlesAnsweredBlockedAndFailed() {
        verify(llm).jsonWorstCase(GeminiQaQuestionGenerator.SLOT);
        QaPrompt prompt = new QaPrompt("Check tone", "input", "body");

        when(llm.generateJson(eq(GeminiQaQuestionGenerator.SLOT), anyString(), eq(GeminiQaQuestionGenerator.SCHEMA)))
                .thenReturn(new LlmJsonResult.Answered("[{\"id\":\"q1\"}]", "gemini", 10, 20));
        assertThat(generator.questionsJson(prompt)).contains("[{\"id\":\"q1\"}]");

        when(llm.generateJson(eq(GeminiQaQuestionGenerator.SLOT), anyString(), eq(GeminiQaQuestionGenerator.SCHEMA)))
                .thenReturn(new LlmJsonResult.Blocked("SAFETY"));
        assertThat(generator.questionsJson(prompt)).isEmpty();

        when(llm.generateJson(eq(GeminiQaQuestionGenerator.SLOT), anyString(), eq(GeminiQaQuestionGenerator.SCHEMA)))
                .thenReturn(new LlmJsonResult.Failed(LlmJsonResult.Kind.TIMEOUT));
        assertThat(generator.questionsJson(prompt)).isEmpty();
    }

    @Test
    void formatsUserTextWithNonBlankSectionsOnly() {
        String full = GeminiQaQuestionGenerator.userText(new QaPrompt("instr", "run-in", "content"));
        assertThat(full)
                .contains("<<<INSTRUCTION>>>\ninstr\n<<<END INSTRUCTION>>>")
                .contains("<<<RUN INPUT>>>\nrun-in\n<<<END RUN INPUT>>>")
                .contains("<<<CONTENT>>>\ncontent\n<<<END CONTENT>>>");

        String sparse = GeminiQaQuestionGenerator.userText(new QaPrompt(null, "  ", "only content"));
        assertThat(sparse)
                .doesNotContain("<<<INSTRUCTION>>>")
                .doesNotContain("<<<RUN INPUT>>>")
                .contains("<<<CONTENT>>>\nonly content\n<<<END CONTENT>>>");
    }
}
