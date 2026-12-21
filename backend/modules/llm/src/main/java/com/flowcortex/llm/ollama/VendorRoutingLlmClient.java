package com.flowcortex.llm.ollama;

import com.flowcortex.llm.api.LlmClient;
import com.flowcortex.llm.api.LlmJsonRequest;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmTextRequest;
import com.flowcortex.llm.api.LlmTextResult;
import com.flowcortex.llm.gateway.ModelVendor;

/**
 * The one {@link LlmClient}: a model id starting {@code ollama/} goes to the Ollama client, every other id (Ark
 * ids included, as before) to the Gemini client.
 */
public final class VendorRoutingLlmClient implements LlmClient {

    private final LlmClient gemini;

    private final LlmClient ollama;

    public VendorRoutingLlmClient(LlmClient gemini, LlmClient ollama) {
        this.gemini = gemini;
        this.ollama = ollama;
    }

    @Override
    public LlmJsonResult generateJson(LlmJsonRequest request) {
        return delegate(request.model()).generateJson(request);
    }

    @Override
    public LlmTextResult generateText(LlmTextRequest request) {
        return delegate(request.model()).generateText(request);
    }

    private LlmClient delegate(String model) {
        return ModelVendor.of(model) == ModelVendor.OLLAMA ? ollama : gemini;
    }
}
