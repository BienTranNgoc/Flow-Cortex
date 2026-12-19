package com.flowcortex.llm.ollama;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.LlmClient;
import com.flowcortex.llm.api.LlmJsonRequest;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmTextRequest;
import com.flowcortex.llm.api.LlmTextResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class VendorRoutingLlmClientTest {

    private static final LlmClient GEMINI = new Tagged("gemini");
    private static final LlmClient OLLAMA = new Tagged("ollama");
    private final VendorRoutingLlmClient router = new VendorRoutingLlmClient(GEMINI, OLLAMA);

    @ParameterizedTest
    @ValueSource(strings = {"ollama/x", "Ollama/x", "OLLAMA/qwen2.5:3b"})
    void anOllamaKeyGoesToTheOllamaDelegateForBothMethods(String model) {
        assertThat(router.generateText(new LlmTextRequest(model, null, "p", 0.1, 10)))
                .isEqualTo(new LlmTextResult.Answered("ollama", model, 0, 0));
        assertThat(router.generateJson(new LlmJsonRequest(model, null, "p", null, 0.1, 10)))
                .isEqualTo(new LlmJsonResult.Answered("ollama", model, 0, 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"gemini-3.8-flash", "seed-1-6", "glm-4", "something-else"})
    void everyOtherKeyGoesToTheGeminiDelegateForBothMethods(String model) {
        assertThat(router.generateText(new LlmTextRequest(model, null, "p", 0.1, 10)))
                .isEqualTo(new LlmTextResult.Answered("gemini", model, 0, 0));
        assertThat(router.generateJson(new LlmJsonRequest(model, null, "p", null, 0.1, 10)))
                .isEqualTo(new LlmJsonResult.Answered("gemini", model, 0, 0));
    }

    @Test
    void aFailureOfTheDelegateIsReturnedUnchanged() {
        LlmClient failing = new LlmClient() {
            @Override
            public LlmJsonResult generateJson(LlmJsonRequest request) {
                return new LlmJsonResult.Failed(Kind.TIMEOUT);
            }

            @Override
            public LlmTextResult generateText(LlmTextRequest request) {
                return new LlmTextResult.Failed(Kind.TIMEOUT);
            }
        };

        assertThat(new VendorRoutingLlmClient(GEMINI, failing)
                .generateText(new LlmTextRequest("ollama/x", null, "p", 0.1, 10)))
                .isEqualTo(new LlmTextResult.Failed(Kind.TIMEOUT));
    }

    private record Tagged(String tag) implements LlmClient {

        @Override
        public LlmJsonResult generateJson(LlmJsonRequest request) {
            return new LlmJsonResult.Answered(tag, request.model(), 0, 0);
        }

        @Override
        public LlmTextResult generateText(LlmTextRequest request) {
            return new LlmTextResult.Answered(tag, request.model(), 0, 0);
        }
    }
}
