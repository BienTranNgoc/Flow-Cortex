package com.flowcortex.chat.turn;

import com.flowcortex.llm.api.LlmChatClient;
import com.flowcortex.llm.api.LlmChatListener;
import com.flowcortex.llm.api.LlmChatOutcome;
import com.flowcortex.llm.api.LlmChatRequest;
import com.flowcortex.llm.api.LlmChatTurn;
import java.util.Locale;

/** Passes every round of one turn to the model and adds up what the provider counted, however the turn ends. */
final class TurnUsage implements LlmChatClient {

    enum State {
        /** Every round came with the provider's final count, and no attempt that used tokens was given up. */
        KNOWN,
        /** Some round or given-up attempt was not counted, or was cut early; the tokens are a lower bound. */
        PARTIAL,
        /** No round had a count. */
        UNKNOWN;

        String wire() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private final LlmChatTurn turn;
    private int inputTokens;
    private int outputTokens;
    private boolean counted;
    private boolean gaps;

    TurnUsage(LlmChatTurn turn) {
        this.turn = turn;
    }

    @Override
    public LlmChatOutcome stream(LlmChatRequest request, LlmChatListener listener) {
        boolean finalCount = false;
        try {
            LlmChatOutcome outcome = turn.stream(request, listener);
            LlmChatOutcome.Usage usage = outcome.usage();
            if (usage != null) {
                counted = true;
                inputTokens += usage.inputTokens();
                outputTokens += usage.outputTokens();
                finalCount = !(outcome instanceof LlmChatOutcome.Cancelled
                        || outcome instanceof LlmChatOutcome.Failed);
            }
            return outcome;
        } finally {
            gaps |= !finalCount;
        }
    }

    /** The model that answered or was asked last; {@code null} when no request was made. */
    String model() {
        return turn.model();
    }

    int inputTokens() {
        return inputTokens;
    }

    int outputTokens() {
        return outputTokens;
    }

    State state() {
        if (!counted) {
            return State.UNKNOWN;
        }
        return gaps || turn.abandonedUsage() ? State.PARTIAL : State.KNOWN;
    }
}
