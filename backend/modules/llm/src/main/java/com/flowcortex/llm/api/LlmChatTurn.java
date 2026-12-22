package com.flowcortex.llm.api;

/**
 * One member turn, made of one or more rounds, on the chat's model chain. It is not safe for concurrent use.
 *
 * <p>A round's {@code request.model()} is asked only while no chain is set; otherwise the chain replaces it. A
 * model that fails before it streamed any text or tool call is retried and then followed by the next model of the
 * chain. Once a model has answered anything, every later round of the turn stays on it, because the history then
 * holds that provider's own state.
 */
public interface LlmChatTurn extends LlmChatClient {

    /**
     * The configured id of the model that answered, or of the last one asked when none did; {@code null} before
     * the first request.
     */
    String model();
}
