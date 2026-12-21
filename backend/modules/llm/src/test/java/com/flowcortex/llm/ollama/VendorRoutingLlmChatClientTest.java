package com.flowcortex.llm.ollama;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.LlmChatClient;
import com.flowcortex.llm.api.LlmChatListener;
import com.flowcortex.llm.api.LlmChatOutcome;
import com.flowcortex.llm.api.LlmChatRequest;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmTurn;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class VendorRoutingLlmChatClientTest {

    private static final LlmChatClient GEMINI = new Tagged("gemini");
    private static final LlmChatClient OLLAMA = new Tagged("ollama");
    private final VendorRoutingLlmChatClient router = new VendorRoutingLlmChatClient(GEMINI, OLLAMA);

    private static LlmChatRequest request(String model) {
        return new LlmChatRequest(model, null, List.of(new LlmTurn.User("Hi")), List.of(), 0.4, 100, "en");
    }

    private static LlmChatListener listener() {
        return new LlmChatListener() {
            @Override
            public void onText(String chunk) {
            }

            @Override
            public void onToolCall(String name, String argsJson, String providerState) {
            }

            @Override
            public boolean cancelled() {
                return false;
            }
        };
    }

    @ParameterizedTest
    @ValueSource(strings = {"ollama/x", "Ollama/x", "OLLAMA/qwen2.5:3b"})
    void anOllamaKeyGoesToTheOllamaDelegate(String model) {
        assertThat(router.stream(request(model), listener()))
                .isEqualTo(new LlmChatOutcome.Finished("ollama", 0, 0, List.of()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"gemini-3.5-flash", "gemini-3.8-flash", "something-else"})
    void everyOtherKeyGoesToTheGeminiDelegate(String model) {
        assertThat(router.stream(request(model), listener()))
                .isEqualTo(new LlmChatOutcome.Finished("gemini", 0, 0, List.of()));
    }

    @Test
    void aFailureOfTheDelegateIsReturnedUnchanged() {
        LlmChatClient failing = (request, listener) -> new LlmChatOutcome.Failed(LlmJsonResult.Kind.TIMEOUT);

        assertThat(new VendorRoutingLlmChatClient(GEMINI, failing).stream(request("ollama/x"), listener()))
                .isEqualTo(new LlmChatOutcome.Failed(LlmJsonResult.Kind.TIMEOUT));
    }

    private record Tagged(String tag) implements LlmChatClient {

        @Override
        public LlmChatOutcome stream(LlmChatRequest request, LlmChatListener listener) {
            return new LlmChatOutcome.Finished(tag, 0, 0, List.of());
        }
    }
}
