package com.flowcortex.llm.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.LlmChatListener;
import com.flowcortex.llm.api.LlmChatOutcome;
import com.flowcortex.llm.api.LlmChatOutcome.Cancelled;
import com.flowcortex.llm.api.LlmChatOutcome.Failed;
import com.flowcortex.llm.api.LlmChatOutcome.Finished;
import com.flowcortex.llm.api.LlmChatOutcome.Usage;
import com.flowcortex.llm.api.LlmChatRequest;
import com.flowcortex.llm.api.LlmChatTurn;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmTurn;
import com.flowcortex.llm.cooldown.CooldownGate;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The chat's walk over its chain, with a scripted client. */
class ChatGatewayTest {

    private static final String DEFAULT = "gemini-3.5-flash";
    private static final String LITE = "gemini-3.5-flash-lite";
    private static final String FLASH = "gemini-3.8-flash";
    private static final Duration WAIT = Duration.ofSeconds(1);

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final CooldownGate cooldown = mock(CooldownGate.class);
    private final List<String> asked = new ArrayList<>();
    private final List<Duration> waits = new ArrayList<>();
    private final Deque<Function<LlmChatListener, LlmChatOutcome>> script = new ArrayDeque<>();
    private final Listener listener = new Listener();

    private List<String> chain = List.of(LITE, FLASH);
    private Set<String> unkeyed = Set.of();
    private Map<String, Boolean> flags = Map.of();
    private Runnable duringWait = () -> { };

    private static final class Listener implements LlmChatListener {
        private final List<String> texts = new ArrayList<>();
        private boolean cancelled;

        @Override
        public void onText(String chunk) {
            texts.add(chunk);
        }

        @Override
        public void onToolCall(String name, String argsJson, String providerState) {
        }

        @Override
        public boolean cancelled() {
            return cancelled;
        }
    }

    private LlmChatTurn open() {
        return new ChatGateway((request, to) -> {
            asked.add(request.model());
            return script.remove().apply(to);
        }, () -> chain, model -> !unkeyed.contains(model), ids -> flags, cooldown,
                new ChatChainProperties(DEFAULT, 2, List.of(WAIT)), wait -> {
                    waits.add(wait);
                    duringWait.run();
                }, new SlotTelemetry(meters, ObservationRegistry.NOOP)).open();
    }

    private static LlmChatRequest request() {
        return new LlmChatRequest(DEFAULT, null, List.of(new LlmTurn.User("hi")), List.of(), 0.4, 1024, "en");
    }

    private void answers(LlmChatOutcome... outcomes) {
        for (LlmChatOutcome outcome : outcomes) {
            script.add(to -> outcome);
        }
    }

    private static Finished finished() {
        return new Finished("v", 5, 3, List.of());
    }

    @AfterEach
    void clearInterrupt() {
        Thread.interrupted();
    }

    @Test
    void withNoChainTheRequestsOwnModelIsAsked() {
        chain = List.of();
        answers(finished());
        LlmChatTurn turn = open();

        assertThat(turn.model()).isNull();
        assertThat(turn.stream(request(), listener)).isEqualTo(finished());
        assertThat(asked).containsExactly(DEFAULT);
        assertThat(turn.model()).isEqualTo(DEFAULT);
    }

    @Test
    void withNoChainACommaSeparatedRequestModelIsWalkedInOrder() {
        chain = List.of();
        LlmChatRequest request = request().withModel(LITE + ", " + FLASH + ", ," + LITE);
        answers(new Failed(Kind.REJECTED, 404), finished(), finished());
        LlmChatTurn turn = open();

        assertThat(turn.stream(request, listener)).isEqualTo(finished());
        assertThat(turn.model()).isEqualTo(FLASH);
        assertThat(turn.stream(request, listener)).isEqualTo(finished());

        assertThat(asked).containsExactly(LITE, FLASH, FLASH);
    }

    @Test
    void aChosenChainWinsOverACommaSeparatedRequestModel() {
        chain = List.of(FLASH);
        answers(finished());

        open().stream(request().withModel(DEFAULT + "," + LITE), listener);

        assertThat(asked).containsExactly(FLASH);
    }

    @Test
    void anOutageIsRetriedAfterTheWaitThenTheNextModelAnswers() {
        answers(new Failed(Kind.UPSTREAM, 503), new Failed(Kind.TIMEOUT), finished());
        LlmChatTurn turn = open();

        assertThat(turn.stream(request(), listener)).isEqualTo(finished());

        assertThat(asked).containsExactly(LITE, LITE, FLASH);
        assertThat(waits).containsExactly(WAIT);
        assertThat(turn.model()).isEqualTo(FLASH);
        verify(cooldown).recordFailure(LITE, ModelVendor.GEMINI, "upstream");
        verify(cooldown).recordFailure(LITE, ModelVendor.GEMINI, "timeout");
        assertThat(meters.get("llm.chat.fallback").tag("model", LITE).counter().count()).isEqualTo(1);
    }

    @Test
    void aQuotaRefusalAndARejectedRequestMoveOnWithoutARetry() {
        answers(new Failed(Kind.QUOTA_EXCEEDED, 429), new Failed(Kind.REJECTED, 400));

        assertThat(open().stream(request(), listener)).isEqualTo(new Failed(Kind.QUOTA_EXCEEDED, 400));

        assertThat(asked).containsExactly(LITE, FLASH);
        assertThat(waits).isEmpty();
        verify(cooldown, never()).recordFailure(FLASH, ModelVendor.GEMINI, "rejected");
    }

    @Test
    void aFailureAfterTheFirstTextIsNeitherRetriedNorMovedOnButCountsForTheCooldown() {
        script.add(to -> {
            to.onText("Hel");
            return new Failed(Kind.UPSTREAM);
        });

        assertThat(open().stream(request(), listener)).isEqualTo(new Failed(Kind.UPSTREAM));

        assertThat(asked).containsExactly(LITE);
        assertThat(listener.texts).containsExactly("Hel");
        verify(cooldown).recordFailure(LITE, ModelVendor.GEMINI, "upstream");
    }

    @Test
    void aFailureAfterAToolCallIsNotMovedOn() {
        script.add(to -> {
            to.onToolCall("find_workflows", "{}", "sig");
            return new Failed(Kind.UPSTREAM);
        });

        assertThat(open().stream(request(), listener)).isInstanceOf(Failed.class);

        assertThat(asked).containsExactly(LITE);
    }

    @Test
    void laterRoundsStayOnTheModelThatAnsweredEvenWhenItFails() {
        answers(new Failed(Kind.REJECTED, 404), finished(), new Failed(Kind.UPSTREAM), new Failed(Kind.UPSTREAM));
        LlmChatTurn turn = open();

        turn.stream(request(), listener);
        LlmChatOutcome second = turn.stream(request(), listener);

        assertThat(second).isEqualTo(new Failed(Kind.UPSTREAM));
        assertThat(asked).containsExactly(LITE, FLASH, FLASH, FLASH);
    }

    @Test
    void aBlockedPromptEndsTheRoundOnTheFirstModel() {
        answers(new LlmChatOutcome.Blocked("SAFETY"));

        assertThat(open().stream(request(), listener)).isEqualTo(new LlmChatOutcome.Blocked("SAFETY"));

        assertThat(asked).containsExactly(LITE);
    }

    @Test
    void aCoolingModelIsSkippedButTheLastOneNever() {
        when(cooldown.coolingAmong(any())).thenReturn(Set.of(LITE, FLASH));
        answers(finished(), finished());
        LlmChatTurn turn = open();

        turn.stream(request(), listener);
        turn.stream(request(), listener);

        assertThat(asked).containsExactly(FLASH, FLASH);
        verify(cooldown, times(1)).coolingAmong(any());
    }

    @Test
    void modelsWithNoKeyOrSwitchedOffAreLeftOut() {
        unkeyed = Set.of(LITE);
        answers(finished());
        open().stream(request(), listener);

        unkeyed = Set.of();
        flags = Map.of(LITE, false);
        answers(finished());
        open().stream(request(), listener);

        assertThat(asked).containsExactly(FLASH, FLASH);
    }

    @Test
    void anUnreadableChainFallsBackToTheRequestsModel() {
        List<String> served = new ArrayList<>();
        LlmChatTurn turn = new ChatGateway((request, to) -> {
            served.add(request.model());
            return finished();
        }, () -> {
            throw new IllegalStateException("db");
        }, model -> true, ids -> Map.of(), cooldown, new ChatChainProperties(DEFAULT, 1, List.of()), waits::add,
                new SlotTelemetry(meters, ObservationRegistry.NOOP)).open();

        assertThat(turn.stream(request(), listener)).isEqualTo(finished());
        assertThat(served).containsExactly(DEFAULT);
    }

    @Test
    void aCancelledTurnAsksNothingMore() {
        script.add(to -> {
            listener.cancelled = true;
            return new Failed(Kind.UPSTREAM);
        });
        LlmChatTurn turn = open();

        assertThat(turn.stream(request(), listener)).isEqualTo(new Cancelled());
        assertThat(turn.stream(request(), listener)).isEqualTo(new Cancelled());

        assertThat(asked).containsExactly(LITE);
    }

    @Test
    void aStopPressedDuringTheRetryWaitAsksNothingMoreAndKeepsTheCount() {
        duringWait = () -> listener.cancelled = true;
        answers(new Failed(Kind.TIMEOUT, 0, new Usage(40, 6)));

        assertThat(open().stream(request(), listener)).isEqualTo(new Cancelled(new Usage(40, 6)));

        assertThat(asked).containsExactly(LITE);
        assertThat(waits).containsExactly(WAIT);
    }

    @Test
    void anAttemptThatUsedTokensIsReportedWhenARetryAnswers() {
        answers(new Failed(Kind.UPSTREAM, 0, new Usage(40, 6)), finished());
        LlmChatTurn turn = open();

        assertThat(turn.stream(request(), listener)).isEqualTo(finished());

        assertThat(asked).containsExactly(LITE, LITE);
        assertThat(turn.abandonedUsage()).isTrue();
    }

    @Test
    void anUncountedAttemptIsReportedWhenTheNextModelAnswers() {
        answers(new Failed(Kind.UNREACHABLE), new Failed(Kind.TIMEOUT), finished());
        LlmChatTurn turn = open();

        turn.stream(request(), listener);

        assertThat(asked).containsExactly(LITE, LITE, FLASH);
        assertThat(turn.abandonedUsage()).isTrue();
    }

    @Test
    void refusedAndUnreachableAttemptsUsedNoTokens() {
        answers(new Failed(Kind.UPSTREAM, 503), new Failed(Kind.UNREACHABLE), finished());
        LlmChatTurn turn = open();

        turn.stream(request(), listener);

        assertThat(asked).containsExactly(LITE, LITE, FLASH);
        assertThat(turn.abandonedUsage()).isFalse();
    }

    @Test
    void anInterruptEndsTheRoundWithoutARetryOrACooldownFault() {
        script.add(to -> {
            Thread.currentThread().interrupt();
            return new Failed(Kind.UPSTREAM);
        });

        assertThat(open().stream(request(), listener)).isEqualTo(new Failed(Kind.UPSTREAM));

        assertThat(asked).containsExactly(LITE);
        verify(cooldown, never()).recordFailure(any(), any(), any());
    }

    @Test
    void settingsThatDoNotFitAreRefusedAtStartup() {
        assertThatIllegalArgumentException().isThrownBy(() -> new ChatChainProperties(" ", 1, List.of()));
        assertThatIllegalArgumentException().isThrownBy(() -> new ChatChainProperties(DEFAULT, 0, List.of()));
        assertThatIllegalArgumentException().isThrownBy(() -> new ChatChainProperties(DEFAULT, 2, List.of()));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ChatChainProperties(DEFAULT, 2, List.of(Duration.ofSeconds(-1))));
    }
}
