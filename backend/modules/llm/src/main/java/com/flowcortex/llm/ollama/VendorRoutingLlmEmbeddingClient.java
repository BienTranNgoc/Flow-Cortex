package com.flowcortex.llm.ollama;

import com.flowcortex.llm.api.EmbeddingProperties;
import com.flowcortex.llm.api.LlmEmbeddingClient;
import com.flowcortex.llm.gateway.ModelVendor;
import java.util.List;
import java.util.Optional;

/**
 * The one {@link LlmEmbeddingClient}: a configured embedding model starting {@code ollama/} goes to the Ollama
 * client, every other model to the Gemini client, which is reached exactly as before.
 */
public final class VendorRoutingLlmEmbeddingClient implements LlmEmbeddingClient {

    private final LlmEmbeddingClient chosen;

    private final String model;

    public VendorRoutingLlmEmbeddingClient(LlmEmbeddingClient gemini, LlmEmbeddingClient ollama,
            EmbeddingProperties properties) {
        this.model = properties.model();
        this.chosen = ModelVendor.of(model) == ModelVendor.OLLAMA ? ollama : gemini;
    }

    @Override
    public Optional<float[]> embed(String text, String taskType) {
        return chosen.embed(text, taskType);
    }

    @Override
    public List<Optional<float[]>> embedAll(List<String> texts, String taskType) {
        return chosen.embedAll(texts, taskType);
    }

    @Override
    public int batchSize() {
        return chosen.batchSize();
    }

    @Override
    public boolean configured() {
        return chosen.configured();
    }

    @Override
    public String model() {
        return model;
    }
}
