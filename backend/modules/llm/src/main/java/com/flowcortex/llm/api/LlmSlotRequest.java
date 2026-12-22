package com.flowcortex.llm.api;

import java.time.Duration;
import java.util.List;

/**
 * One JSON-mode call on a slot. Everything here is sent to the provider, so it must never carry a
 * name, an email, a user, session or network id. {@code responseSchemaJson} is the provider's schema
 * object as JSON text; a {@code null} system instruction, schema or temperature is left out of the
 * call. The slot's models, their output ceiling and their safeguards are the llm module's to choose.
 *
 * @param deadline the most time the whole call may take, or {@code null} for the slot's own bounds alone
 * @param video one video the answer is about, or {@code null}; only the models of the Ark family can read it
 */
public record LlmSlotRequest(String slot, String systemInstruction, String userText, String responseSchemaJson,
        Double temperature, Duration deadline, LlmVideo video, List<LlmImage> images) {

    private static final double MAX_TEMPERATURE = 2.0;

    public LlmSlotRequest {
        images = List.copyOf(images);
        if (video != null && !images.isEmpty()) {
            throw new IllegalArgumentException("a slot request takes video or images");
        }
        if (slot == null || slot.isBlank()) {
            throw new IllegalArgumentException("slot must not be blank");
        }
        if (userText == null || userText.isBlank()) {
            throw new IllegalArgumentException("userText must not be blank");
        }
        if (temperature != null && !(temperature >= 0 && temperature <= MAX_TEMPERATURE)) {
            throw new IllegalArgumentException("temperature must be 0-" + MAX_TEMPERATURE);
        }
        if (deadline != null && (deadline.isZero() || deadline.isNegative())) {
            throw new IllegalArgumentException("deadline must be positive, got " + deadline);
        }
    }

    public LlmSlotRequest(String slot, String systemInstruction, String userText, String responseSchemaJson,
            Double temperature, Duration deadline, LlmVideo video) {
        this(slot, systemInstruction, userText, responseSchemaJson, temperature, deadline, video, List.of());
    }

    /** A call with no deadline and no video. */
    public LlmSlotRequest(String slot, String systemInstruction, String userText, String responseSchemaJson,
            Double temperature) {
        this(slot, systemInstruction, userText, responseSchemaJson, temperature, null, null);
    }
}
