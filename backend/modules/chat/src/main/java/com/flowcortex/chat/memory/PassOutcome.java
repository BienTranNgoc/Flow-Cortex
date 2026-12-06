package com.flowcortex.chat.memory;

import com.flowcortex.llm.api.LlmJsonResult;

/**
 * What a pass does with what it found, decided in one ordered arbiter: a gone conversation or a moved cursor
 * discards; nothing to send advances; a model failure, a refusal or text that is not the expected JSON keeps the
 * cursor; anything parsed applies. {@code label} is the outcome name logged and counted; {@code dueNow} asks for
 * another pass at once because the batch was cut. Pure.
 */
record PassOutcome(Action action, String label, int throughSeq, boolean dueNow) {

    enum Action { DISCARD, ADVANCE, KEEP_CURSOR, APPLY }

    /** {@code result} and {@code parsed} are null when no model call was made. */
    static PassOutcome decide(PassBatch batch, LlmJsonResult result, VerdictParser.Parsed parsed,
            boolean cursorStillAt, boolean conversationExists) {
        if (!conversationExists || !cursorStillAt) {
            return new PassOutcome(Action.DISCARD, "discarded", batch.throughSeq(), false);
        }
        if (batch.sent().isEmpty()) {
            return new PassOutcome(Action.ADVANCE, "advanced", batch.throughSeq(), false);
        }
        if (!(result instanceof LlmJsonResult.Answered)) {
            String label = result instanceof LlmJsonResult.Blocked ? "blocked" : "failed";
            return new PassOutcome(Action.KEEP_CURSOR, label, batch.throughSeq(), false);
        }
        if (parsed == null || parsed.malformed()) {
            return new PassOutcome(Action.KEEP_CURSOR, "malformed", batch.throughSeq(), false);
        }
        return new PassOutcome(Action.APPLY, "applied", batch.throughSeq(), batch.cut());
    }
}
