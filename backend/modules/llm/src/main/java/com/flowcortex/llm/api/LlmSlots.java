package com.flowcortex.llm.api;

import java.time.Duration;

/**
 * Calls the model by purpose: a slot names an ordered model list, the attempts each model gets and the
 * waits between them, all configured in the llm module. Never throws for a provider problem: an
 * outage, a quota refusal or a rejected call comes back as a {@code Failed} result.
 *
 * <p>An unknown slot throws {@link IllegalArgumentException}. An interrupt of the calling thread ends
 * the call with an {@link IllegalStateException} that carries no provider code, with the interrupt
 * flag set and no further request sent. That covers the upload and the polls of a video too: an
 * interrupted call leaves no request behind and never waits on one.
 *
 * <p>A request's {@code deadline} bounds the whole call: each attempt gets at most the time left less a
 * margin, and a wait, a retry or a model that no longer fits ends the call with a {@code TIMEOUT}
 * failure instead. A request with a video goes to the Ark models of the slot only.
 */
public interface LlmSlots {

    /**
     * The inline tag a caller puts between two lines of one {@link #speak} text. The Gemini speech model reads it
     * as a pause; a vendor that voices long text in parts splits at it, so a part never ends mid-line.
     */
    String SPEECH_PAUSE = " <long pause> ";

    /**
     * Asks the slot's models for a JSON answer to {@code request}. A schema the provider would refuse
     * throws {@link IllegalArgumentException} before any request is sent.
     */
    LlmJsonResult generateJson(LlmSlotRequest request);

    /** Asks the slot's models for a JSON answer that follows {@code responseSchemaJson} (nullable). */
    default LlmJsonResult generateJson(String slot, String userText, String responseSchemaJson) {
        return generateJson(new LlmSlotRequest(slot, null, userText, responseSchemaJson, null));
    }

    /** Voices {@code text} with {@code voice} in one request on the slot's voice models. */
    LlmSpeechResult speak(String slot, String text, String voice);

    /** The longest {@link #generateJson} may take: every attempt timing out, every wait taken, on every model. */
    Duration jsonWorstCase(String slot);

    /** The longest {@link #speak} may take: every attempt on the first model, one call on each later one. */
    Duration speechWorstCase(String slot);

    /**
     * Whether {@link #generateJson} on {@code slot} can reach a model: the slot lists one whose vendor has a key
     * (or an Ollama base URL). With none, every call fails {@code REJECTED}.
     */
    boolean canServe(String slot);

    /**
     * Whether {@link #speak} on {@code slot} can reach a model: only Gemini voices, so the slot must list a
     * Gemini model and the Gemini key must be set.
     */
    boolean canSpeak(String slot);
}
