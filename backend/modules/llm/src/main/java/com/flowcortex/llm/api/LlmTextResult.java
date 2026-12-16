package com.flowcortex.llm.api;

/** What one plain-text call on {@link LlmClient#generateText} came to. */
public sealed interface LlmTextResult permits LlmTextResult.Answered, LlmTextResult.Blocked, LlmTextResult.Failed {

    /** {@code text} is the model's plain-text answer along with the responding model and token counts. */
    record Answered(String text, String model, int inputTokens, int outputTokens) implements LlmTextResult {
    }

    /** The provider refused the prompt or the answer for safety; {@code reason} is its own code. */
    record Blocked(String reason) implements LlmTextResult {
    }

    record Failed(LlmJsonResult.Kind kind) implements LlmTextResult {
    }
}
