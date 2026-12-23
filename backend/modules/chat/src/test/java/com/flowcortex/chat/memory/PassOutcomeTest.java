package com.flowcortex.chat.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.chat.memory.PassBatch.Sent;
import com.flowcortex.chat.memory.PassOutcome.Action;
import com.flowcortex.chat.memory.VerdictParser.Parsed;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Answered;
import com.flowcortex.llm.api.LlmJsonResult.Blocked;
import com.flowcortex.llm.api.LlmJsonResult.Failed;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class PassOutcomeTest {

    private static final Sent MESSAGE = new Sent(7, "user", "a", Instant.EPOCH);
    private static final PassBatch SENDS = new PassBatch(List.of(MESSAGE), 8, false);
    private static final PassBatch SENDS_CUT = new PassBatch(List.of(MESSAGE), 8, true);
    private static final PassBatch SKIPS_ONLY = new PassBatch(List.of(), 10, false);
    private static final LlmJsonResult ANSWERED = new Answered("{}", "m", 1, 1);
    private static final Parsed PARSED = new Parsed(false, List.of());

    @Test
    void aGoneConversationOrAMovedCursorDiscardsBeforeAnythingElse() {
        assertThat(PassOutcome.decide(SENDS, ANSWERED, PARSED, true, false).action()).isEqualTo(Action.DISCARD);
        assertThat(PassOutcome.decide(SENDS, ANSWERED, PARSED, false, true).action()).isEqualTo(Action.DISCARD);
        assertThat(PassOutcome.decide(SKIPS_ONLY, null, null, false, true).action()).isEqualTo(Action.DISCARD);
        assertThat(PassOutcome.decide(SENDS, new Failed(Kind.TIMEOUT), null, false, false).label())
                .isEqualTo("discarded");
    }

    @Test
    void nothingToSendAdvancesTheCursorWithoutAModelResult() {
        PassOutcome outcome = PassOutcome.decide(SKIPS_ONLY, null, null, true, true);

        assertThat(outcome.action()).isEqualTo(Action.ADVANCE);
        assertThat(outcome.throughSeq()).isEqualTo(10);
        assertThat(outcome.dueNow()).isFalse();
        assertThat(outcome.label()).isEqualTo("advanced");
    }

    @Test
    void aFailedBlockedOrMalformedAnswerKeepsTheCursor() {
        PassOutcome failed = PassOutcome.decide(SENDS, new Failed(Kind.UPSTREAM), null, true, true);
        PassOutcome blocked = PassOutcome.decide(SENDS, new Blocked("SAFETY"), null, true, true);
        PassOutcome malformed = PassOutcome.decide(SENDS, ANSWERED, new Parsed(true, List.of()), true, true);
        PassOutcome unparsed = PassOutcome.decide(SENDS, ANSWERED, null, true, true);
        PassOutcome unanswered = PassOutcome.decide(SENDS, null, null, true, true);

        assertThat(failed.action()).isEqualTo(Action.KEEP_CURSOR);
        assertThat(failed.label()).isEqualTo("failed");
        assertThat(blocked.action()).isEqualTo(Action.KEEP_CURSOR);
        assertThat(blocked.label()).isEqualTo("blocked");
        assertThat(malformed.action()).isEqualTo(Action.KEEP_CURSOR);
        assertThat(malformed.label()).isEqualTo("malformed");
        assertThat(unparsed.label()).isEqualTo("malformed");
        assertThat(unanswered.action()).isEqualTo(Action.KEEP_CURSOR);
        assertThat(unanswered.label()).isEqualTo("failed");
    }

    @Test
    void aParsedAnswerAppliesAndMovesTheCursorToTheLastExaminedRow() {
        PassOutcome outcome = PassOutcome.decide(SENDS, ANSWERED, PARSED, true, true);

        assertThat(outcome.action()).isEqualTo(Action.APPLY);
        assertThat(outcome.throughSeq()).isEqualTo(8);
        assertThat(outcome.dueNow()).isFalse();
        assertThat(outcome.label()).isEqualTo("applied");
    }

    @Test
    void aCutBatchIsDueAgainAtOnce() {
        assertThat(PassOutcome.decide(SENDS_CUT, ANSWERED, PARSED, true, true).dueNow()).isTrue();
    }
}
