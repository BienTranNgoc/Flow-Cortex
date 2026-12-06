package com.flowcortex.llm.gateway;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSpeechResult;
import com.flowcortex.llm.gemini.GeminiSlotProperties.Slot;
import tools.jackson.databind.JsonNode;

/**
 * One provider's wire: how a request is built, sent and its answer read. The walk over a slot's models,
 * the waits and the telemetry belong to {@link SlotGateway}; a port never retries on its own.
 */
public interface ModelPort {

    /**
     * One JSON request to {@code model}: the slot, the call, its parsed schema ({@code null} for none) and the
     * slot's settings. {@code videoFileId} is the provider's id of the request's video when it was uploaded
     * first; with none, a video of the request travels inside the request.
     */
    record JsonAttempt(String slot, String model, LlmSlotRequest request, JsonNode schema, Slot settings,
            String videoFileId) {

        /** An attempt that carries no uploaded file. */
        public JsonAttempt(String slot, String model, LlmSlotRequest request, JsonNode schema, Slot settings) {
            this(slot, model, request, schema, settings, null);
        }
    }

    /** Whether the provider key is set; with none, every call through this port fails before a request. */
    boolean keyed();

    /** One JSON request; never throws for a provider problem. */
    AttemptResult<LlmJsonResult> sendJson(JsonAttempt attempt);

    /** One speech request; never throws for a provider problem. */
    AttemptResult<LlmSpeechResult> sendSpeech(String slot, String model, String text, String voice);
}
