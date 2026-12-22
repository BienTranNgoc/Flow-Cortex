package com.flowcortex.llm.api;

/**
 * Asks one named model for a JSON or plain-text answer. Sends exactly what the request holds and never throws
 * for a provider problem: a timeout, an outage or a rejected call comes back as a {@code Failed} result.
 */
public interface LlmClient {

    LlmJsonResult generateJson(LlmJsonRequest request);

    LlmTextResult generateText(LlmTextRequest request);
}
