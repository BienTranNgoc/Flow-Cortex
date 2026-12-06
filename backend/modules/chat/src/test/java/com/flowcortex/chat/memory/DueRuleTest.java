package com.flowcortex.chat.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.chat.memory.DueRule.Action;
import org.junit.jupiter.api.Test;

class DueRuleTest {

    @Test
    void anEndedTurnMarksTheConversationDueWhileOn() {
        assertThat(DueRule.onTurnEnded(true, "done")).isEqualTo(Action.MARK_DUE);
        assertThat(DueRule.onTurnEnded(true, "stopped")).isEqualTo(Action.MARK_DUE);
    }

    @Test
    void aFailedTurnSchedulesNothingWhileOn() {
        assertThat(DueRule.onTurnEnded(true, "failed")).isEqualTo(Action.NONE);
    }

    @Test
    void whileOffEveryEndedTurnMovesTheCursorPast() {
        for (String status : new String[] {"done", "stopped", "failed"}) {
            assertThat(DueRule.onTurnEnded(false, status)).as(status).isEqualTo(Action.SKIP_PAST);
        }
    }
}
