package com.flowcortex.llm.api;

/**
 * One member turn, made of one or more rounds, on the chat's model chain. It is not safe for concurrent use.
 *
 * <p>A round's {@code request.model()}, one id or a comma-separated chain, is asked only while no chain is set;
 * otherwise the set chain replaces it. A model that fails before it streamed any text or tool call is retried and
 * then followed by the next model of the chain. Once a model has answered anything, every later round of the turn
 * stays on it, because the history then holds that provider's own state.
 */
public interface LlmChatTurn extends LlmChatClient {

    /**
     * The configured id of the model that answered, or of the last one asked when none did; {@code null} before
     * the first request.
     */
    String model();

    /**
     * True once an attempt that may have used tokens was given up for another one. The returned outcomes do not
     * carry those tokens, so the sum of their usage is a lower bound. An attempt the provider refused, or that
     * never reached it, used none.
     */
    boolean abandonedUsage();
}
