package com.flowcortex.chat.turn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.turn.TurnStore.Stuck;
import com.flowcortex.llm.api.LlmChatOutcome;
import com.flowcortex.llm.api.LlmChatTurn;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmTextCosts;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

class TurnUsageLedgerTest {

    private static final String MODEL = "gemini-3.8-flash";

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final LlmTextCosts costs = mock(LlmTextCosts.class);
    private final TurnUsageLedger ledger = new TurnUsageLedger(jdbc, costs);
    private final TurnJob job = new TurnJob(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, "en", null,
            Instant.EPOCH);

    private static TurnUsage usage(String model, LlmChatOutcome outcome) {
        LlmChatTurn turn = mock(LlmChatTurn.class);
        when(turn.model()).thenReturn(model);
        when(turn.stream(any(), any())).thenReturn(outcome);
        TurnUsage usage = new TurnUsage(turn);
        usage.stream(null, null);
        return usage;
    }

    /** The values of the one insert: outcome, error, state, tokens in, tokens out and cost. */
    private List<Object> written() {
        ArgumentCaptor<Object[]> values = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(anyString(), values.capture());
        return Arrays.asList(values.getValue()).subList(4, 10);
    }

    @Test
    void aCountedTurnIsWrittenWithItsTokensAndCost() {
        when(costs.credits(MODEL, 1000, 200)).thenReturn(Optional.of(new BigDecimal("3.600000")));

        ledger.record(job, "done", null, usage(MODEL, new LlmChatOutcome.Finished("v", 1000, 200, List.of())));

        assertThat(written()).containsExactly("done", null, "known", 1000, 200, new BigDecimal("3.600000"));
    }

    @Test
    void aTurnWithNoCountIsUnknownWithNullsNeverZero() {
        ledger.record(job, "failed", "timeout",
                usage(MODEL, new LlmChatOutcome.Failed(LlmJsonResult.Kind.TIMEOUT)));

        assertThat(written()).containsExactly("failed", "timeout", "unknown", null, null, null);
        verifyNoInteractions(costs);
    }

    @Test
    void aCountedAnswerAfterAnAbandonedAttemptIsPartial() {
        LlmChatTurn turn = mock(LlmChatTurn.class);
        when(turn.model()).thenReturn(MODEL);
        when(turn.abandonedUsage()).thenReturn(true);
        when(turn.stream(any(), any())).thenReturn(new LlmChatOutcome.Finished("v", 10, 2, List.of()));
        when(costs.credits(MODEL, 10, 2)).thenReturn(Optional.of(new BigDecimal("0.036000")));
        TurnUsage usage = new TurnUsage(turn);
        usage.stream(null, null);

        ledger.record(job, "done", null, usage);

        assertThat(written()).containsExactly("done", null, "partial", 10, 2, new BigDecimal("0.036000"));
    }

    @Test
    void anUnreadablePriceKeepsTheTokensWithoutACost() {
        when(costs.credits(anyString(), anyLong(), anyLong())).thenThrow(new IllegalStateException("prices"));

        ledger.record(job, "done", null, usage(MODEL, new LlmChatOutcome.Finished("v", 10, 2, List.of())));

        assertThat(written()).containsExactly("done", null, "known", 10, 2, null);
    }

    @Test
    void aTurnThatNeverAskedAModelWritesNothing() {
        ledger.record(job, "failed", "busy", usage(null, new LlmChatOutcome.Cancelled()));

        verifyNoInteractions(jdbc);
    }

    @Test
    void aFailedWriteIsSwallowed() {
        when(jdbc.update(anyString(), any(Object[].class))).thenThrow(new DataAccessResourceFailureException("db"));

        assertThatCode(() -> {
            ledger.record(job, "done", null, usage(MODEL, new LlmChatOutcome.Finished("v", 10, 2, List.of())));
            ledger.recordSwept(new Stuck(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null));
        }).doesNotThrowAnyException();
    }
}
