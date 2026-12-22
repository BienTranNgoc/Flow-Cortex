package com.flowcortex.chat.memory;

/**
 * What an ended turn does to its conversation's learning state. While remembering is on a {@code done} or
 * {@code stopped} turn marks it due and a failed one does nothing; while off every ended turn moves the cursor
 * past the conversation's messages so they are never learned later. Pure.
 */
final class DueRule {

    enum Action { MARK_DUE, NONE, SKIP_PAST }

    private DueRule() {
    }

    static Action onTurnEnded(boolean enabled, String status) {
        if (!enabled) {
            return Action.SKIP_PAST;
        }
        return "done".equals(status) || "stopped".equals(status) ? Action.MARK_DUE : Action.NONE;
    }
}
