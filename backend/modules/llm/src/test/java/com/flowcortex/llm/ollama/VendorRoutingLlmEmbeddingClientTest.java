package com.flowcortex.llm.ollama;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.EmbeddingProperties;
import com.flowcortex.llm.api.LlmEmbeddingClient;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class VendorRoutingLlmEmbeddingClientTest {

    private static final float GEMINI_MARK = 1f;
    private static final float OLLAMA_MARK = 2f;

    /** Answers a one-element vector that names it, and counts the batch calls it gets. */
    private static final class Tagged implements LlmEmbeddingClient {

        private final float mark;
        private final boolean configured;
        final AtomicInteger batchCalls = new AtomicInteger();

        Tagged(float mark, boolean configured) {
            this.mark = mark;
            this.configured = configured;
        }

        @Override
        public Optional<float[]> embed(String text, String taskType) {
            return Optional.of(new float[] {mark});
        }

        @Override
        public List<Optional<float[]>> embedAll(List<String> texts, String taskType) {
            batchCalls.incrementAndGet();
            return texts.stream().map(t -> embed(t, taskType)).toList();
        }

        @Override
        public int batchSize() {
            return (int) mark * 10;
        }

        @Override
        public boolean configured() {
            return configured;
        }

        @Override
        public String model() {
            return "delegate-" + mark;
        }
    }

    private final Tagged gemini = new Tagged(GEMINI_MARK, false);
    private final Tagged ollama = new Tagged(OLLAMA_MARK, true);

    private VendorRoutingLlmEmbeddingClient router(String model) {
        return new VendorRoutingLlmEmbeddingClient(gemini, ollama, new EmbeddingProperties(model));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ollama/x", "Ollama/x", "OLLAMA/bge-m3"})
    void anOllamaKeyGoesToTheOllamaDelegate(String model) {
        assertThat(router(model).embed("a", "RETRIEVAL_DOCUMENT").orElseThrow()).containsExactly(OLLAMA_MARK);
    }

    @ParameterizedTest
    @ValueSource(strings = {"gemini-embedding-001", "text-embedding-004", "bge-m3"})
    void everyOtherKeyGoesToTheGeminiDelegate(String model) {
        assertThat(router(model).embed("a", "RETRIEVAL_DOCUMENT").orElseThrow()).containsExactly(GEMINI_MARK);
    }

    @Test
    void theDefaultModelGoesToGemini() {
        assertThat(router(null).embed("a", "RETRIEVAL_QUERY").orElseThrow()).containsExactly(GEMINI_MARK);
    }

    @Test
    void aBatchIsHandedToTheChosenDelegateAsOneBatch() {
        List<Optional<float[]>> out = router("ollama/bge-m3").embedAll(List.of("a", "b", "c"), "RETRIEVAL_DOCUMENT");

        assertThat(out).hasSize(3).allSatisfy(v -> assertThat(v.orElseThrow()).containsExactly(OLLAMA_MARK));
        assertThat(ollama.batchCalls.get()).isEqualTo(1);
        assertThat(gemini.batchCalls.get()).isZero();
    }

    @Test
    void batchSizeFollowsTheChosenDelegate() {
        assertThat(router("ollama/bge-m3").batchSize()).isEqualTo((int) OLLAMA_MARK * 10);
        assertThat(router("gemini-embedding-001").batchSize()).isEqualTo((int) GEMINI_MARK * 10);
    }

    @Test
    void configuredFollowsTheChosenDelegate() {
        assertThat(router("ollama/bge-m3").configured()).isTrue();
        assertThat(router("gemini-embedding-001").configured()).isFalse();
    }

    @Test
    void modelIsTheConfiguredKeyWhateverTheDelegateSays() {
        assertThat(router("ollama/bge-m3").model()).isEqualTo("ollama/bge-m3");
        assertThat(router(null).model()).isEqualTo("gemini-embedding-001");
    }
}
