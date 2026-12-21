package com.flowcortex.llm.ollama;

import com.flowcortex.llm.api.LlmChatClient;
import com.flowcortex.llm.api.LlmChatListener;
import com.flowcortex.llm.api.LlmChatOutcome;
import com.flowcortex.llm.api.LlmChatRequest;
import com.flowcortex.llm.gateway.ModelVendor;

/**
 * The one {@link LlmChatClient}: a model id starting {@code ollama/} goes to the Ollama client, every other id to
 * the Gemini client, which is reached exactly as before.
 */
public final class VendorRoutingLlmChatClient implements LlmChatClient {

    private final LlmChatClient gemini;

    private final LlmChatClient ollama;

    public VendorRoutingLlmChatClient(LlmChatClient gemini, LlmChatClient ollama) {
        this.gemini = gemini;
        this.ollama = ollama;
    }

    @Override
    public LlmChatOutcome stream(LlmChatRequest request, LlmChatListener listener) {
        return (ModelVendor.of(request.model()) == ModelVendor.OLLAMA ? ollama : gemini).stream(request, listener);
    }
}
