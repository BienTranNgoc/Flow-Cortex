package com.flowcortex.llm.api;

import java.util.List;

/** What one {@link LlmChatClient#stream} round came to. */
public sealed interface LlmChatOutcome
        permits LlmChatOutcome.Finished, LlmChatOutcome.Truncated, LlmChatOutcome.Cancelled, LlmChatOutcome.Blocked,
        LlmChatOutcome.Failed {

    /**
     * The tokens the provider counted for the round, or {@code null} when it gave no count. A cancelled or failed
     * round carries the count seen before it was cut, which is a lower bound.
     */
    Usage usage();

    /** This outcome with {@code counted} as its usage; a finished or truncated round keeps the count it holds. */
    default LlmChatOutcome withUsage(Usage counted) {
        return switch (this) {
            case Cancelled _ -> new Cancelled(counted);
            case Blocked blocked -> new Blocked(blocked.reason(), counted);
            case Failed failed -> new Failed(failed.kind(), failed.status(), counted);
            case Finished finished -> finished;
            case Truncated truncated -> truncated;
        };
    }

    record Usage(int inputTokens, int outputTokens) {

        /** {@code null} for a pair of zeros: every request has a prompt, so two zeros mean no count was sent. */
        public static Usage counted(int inputTokens, int outputTokens) {
            return inputTokens == 0 && outputTokens == 0 ? null : new Usage(inputTokens, outputTokens);
        }
    }

    /** The round ended normally; {@code toolCalls} are the calls the model asked for, in order. */
    record Finished(String model, int inputTokens, int outputTokens, List<ToolCall> toolCalls)
            implements LlmChatOutcome {

        public Finished {
            toolCalls = List.copyOf(toolCalls);
        }

        @Override
        public Usage usage() {
            return Usage.counted(inputTokens, outputTokens);
        }
    }

    /**
     * The provider stopped at the output cap. The text already streamed to the listener is usable; any tool
     * call of the round is dropped, as it may be incomplete.
     */
    record Truncated(String model, int inputTokens, int outputTokens) implements LlmChatOutcome {

        @Override
        public Usage usage() {
            return Usage.counted(inputTokens, outputTokens);
        }
    }

    record ToolCall(String name, String argsJson, String providerState) {
    }

    /** The listener cancelled; the connection was closed. */
    record Cancelled(Usage usage) implements LlmChatOutcome {

        public Cancelled() {
            this(null);
        }
    }

    /** The provider refused the prompt or the answer for safety; {@code reason} is its own code. */
    record Blocked(String reason, Usage usage) implements LlmChatOutcome {

        public Blocked(String reason) {
            this(reason, null);
        }
    }

    /** {@code status} is the HTTP status the provider refused the request with, or 0 when there was none. */
    record Failed(LlmJsonResult.Kind kind, int status, Usage usage) implements LlmChatOutcome {

        public Failed(LlmJsonResult.Kind kind) {
            this(kind, 0, null);
        }

        public Failed(LlmJsonResult.Kind kind, int status) {
            this(kind, status, null);
        }
    }
}
