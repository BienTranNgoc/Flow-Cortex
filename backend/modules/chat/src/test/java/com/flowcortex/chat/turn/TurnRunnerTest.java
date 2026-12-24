package com.flowcortex.chat.turn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.cards.Attachment;
import com.flowcortex.chat.config.ChatProperties;
import com.flowcortex.chat.memory.MemoryDue;
import com.flowcortex.chat.personal.MemberContext;
import com.flowcortex.chat.quota.ChatQuota;
import com.flowcortex.chat.tools.ChatSurface;
import com.flowcortex.chat.tools.ChatTools;
import com.flowcortex.chat.tools.SurfaceProfile;
import com.flowcortex.chat.tools.SurfaceProfiles;
import com.flowcortex.chat.tools.ToolContext;
import com.flowcortex.chat.tools.ToolDescriptor;
import com.flowcortex.chat.tools.ToolDecider;
import com.flowcortex.chat.tools.ToolPermission;
import com.flowcortex.chat.tools.ToolRegistry;
import com.flowcortex.chat.tools.ToolResult;
import com.flowcortex.chat.tools.ToolRisk;
import com.flowcortex.chat.turn.TurnStore.Turn;
import com.flowcortex.llm.api.LlmChatOutcome;
import com.flowcortex.llm.api.LlmChatTurn;
import com.flowcortex.llm.api.LlmChats;
import com.flowcortex.llm.api.LlmJsonResult;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import tools.jackson.databind.json.JsonMapper;

class TurnRunnerTest {

    private static final Instant NOW = Instant.parse("2026-11-08T05:00:00Z");
    private static final LocalDate DAY = LocalDate.of(2026, 11, 8);
    private static final int WAIT_MS = 5000;

    private final TurnStore store = mock(TurnStore.class);
    private final ChatEvents events = mock(ChatEvents.class);
    private final LlmChatTurn llm = mock(LlmChatTurn.class);
    private final LlmChats chats = () -> llm;
    private final ChatQuota quota = mock(ChatQuota.class);
    private final ChatTelemetry telemetry = mock(ChatTelemetry.class);
    private final TurnUsageLedger usageLedger = mock(TurnUsageLedger.class);
    private final ChatTools tools = mock(ChatTools.class);
    private final MemberContext memberContext = mock(MemberContext.class);
    private final MemoryDue memoryDue = mock(MemoryDue.class);
    private final MessageSource messages = mock(MessageSource.class);
    private TurnRunner runner;
    private Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private static LlmChatOutcome finished() {
        return new LlmChatOutcome.Finished("m", 5, 3, List.of());
    }

    private TurnRunner runner(int threads, int queue) {
        return runner(threads, queue, 6);
    }

    private TurnRunner runner(int threads, int queue, int profileRounds) {
        ChatProperties properties = new ChatProperties(true, "model", new ChatProperties.Quota(100, 5000, 10),
                Duration.ofSeconds(90), Duration.ofSeconds(30), 4, threads, queue, 8192, 1024);
        ToolRegistry registry = new ToolRegistry(List.of(
                new ToolDescriptor("find_workflows", "d", "{}", ToolRisk.READ, false, ToolPermission.MODEL)));
        SurfaceProfiles profiles = new SurfaceProfiles(registry, List.of(
                new SurfaceProfile(ChatSurface.MEMBER_CHAT, List.of("find_workflows"), profileRounds)));
        runner = new TurnRunner(store, events, chats, quota, telemetry, usageLedger, properties,
                clock, tools, profiles, new ToolDecider(registry, profiles),
                JsonMapper.builder().build(), memberContext, memoryDue, messages);
        return runner;
    }

    private TurnJob job(Instant deadline) {
        return new TurnJob(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, "en", DAY, deadline);
    }

    private void alive() {
        when(store.stopRequested(any())).thenReturn(Optional.of(false));
        when(store.window(any(), anyInt(), anyInt())).thenReturn(
                List.of(new Turn("user", "text", "done", "hi", null, null, null, null)));
    }

    @AfterEach
    void stop() {
        runner.shutdown();
    }

    @Test
    void aFinishedAnswerIsStreamedStoredAsDoneAndAnnounced() {
        alive();
        when(llm.stream(any(), any())).thenAnswer(call -> {
            call.<com.flowcortex.llm.api.LlmChatListener>getArgument(1).onText("Hello ");
            call.<com.flowcortex.llm.api.LlmChatListener>getArgument(1).onText("[a](https://x.example) world");
            return finished();
        });
        when(store.finish(any(), eq("done"), any(), any())).thenReturn(1);
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        verify(store, timeout(WAIT_MS)).finish(job.assistantId(), "done", "Hello a world", null);
        verify(events, timeout(WAIT_MS)).updated(job.conversationId(), job.assistantId());
        verify(events).delta(job.conversationId(), job.assistantId(), 0, "Hello ");
        verify(events).delta(job.conversationId(), job.assistantId(), 6, "[a](https://x.example) world");
        verify(quota, never()).refund(any(), any());
    }

    @Test
    void aBlankAnswerFailsAsEmptyAndRefundsTheCharge() {
        alive();
        when(llm.stream(any(), any())).thenReturn(finished());
        when(store.finish(any(), eq("failed"), any(), any())).thenReturn(1);
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        verify(store, timeout(WAIT_MS)).finish(job.assistantId(), "failed", "", "{\"error\":\"empty\"}");
        verify(quota, timeout(WAIT_MS)).refund(job.ownerId(), DAY);
    }

    @Test
    void anAnswerCutOffAtTheOutputCapIsKeptAsDoneAndNotRefunded() {
        alive();
        when(llm.stream(any(), any())).thenAnswer(call -> {
            call.<com.flowcortex.llm.api.LlmChatListener>getArgument(1).onText("A long answer that stops mid");
            return new LlmChatOutcome.Truncated("m", 5, 8192);
        });
        when(store.finish(any(), eq("done"), any(), any())).thenReturn(1);
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        verify(store, timeout(WAIT_MS)).finish(job.assistantId(), "done", "A long answer that stops mid", null);
        verify(quota, never()).refund(any(), any());
    }

    @Test
    void anAnswerCutOffBeforeAnyTextFailsAsEmptyAndRefundsTheCharge() {
        alive();
        when(llm.stream(any(), any())).thenReturn(new LlmChatOutcome.Truncated("m", 5, 8192));
        when(store.finish(any(), eq("failed"), any(), any())).thenReturn(1);
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        verify(store, timeout(WAIT_MS)).finish(job.assistantId(), "failed", "", "{\"error\":\"empty\"}");
        verify(quota, timeout(WAIT_MS)).refund(job.ownerId(), DAY);
    }

    @Test
    void theRequestCarriesTheConfiguredOutputCapAndThinkingBudget() {
        alive();
        when(llm.stream(any(), any())).thenReturn(finished());
        when(store.finish(any(), any(), any(), any())).thenReturn(1);
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        org.mockito.ArgumentCaptor<com.flowcortex.llm.api.LlmChatRequest> sent =
                org.mockito.ArgumentCaptor.forClass(com.flowcortex.llm.api.LlmChatRequest.class);
        verify(llm, timeout(WAIT_MS)).stream(sent.capture(), any());
        assertThat(sent.getValue().maxOutputTokens()).isEqualTo(8192);
        assertThat(sent.getValue().thinkingBudget()).isEqualTo(1024);
    }

    @Test
    void aProviderFailureAndABlockedPromptEachFailTheTurnWithTheirOwnCode() {
        alive();
        when(store.finish(any(), eq("failed"), any(), any())).thenReturn(1);
        when(llm.stream(any(), any())).thenReturn(new LlmChatOutcome.Failed(LlmJsonResult.Kind.UPSTREAM),
                new LlmChatOutcome.Blocked("safety"));
        TurnJob first = job(NOW.plusSeconds(60));
        TurnJob second = job(NOW.plusSeconds(60));

        TurnRunner started = runner(1, 2);
        started.start(first);
        started.start(second);

        verify(store, timeout(WAIT_MS)).finish(first.assistantId(), "failed", "", "{\"error\":\"upstream\"}");
        verify(store, timeout(WAIT_MS)).finish(second.assistantId(), "failed", "", "{\"error\":\"blocked\"}");
    }

    @Test
    void aStopRequestedMidAnswerEndsItAsStoppedKeepingTheTextSoFar() {
        when(store.window(any(), anyInt(), anyInt())).thenReturn(
                List.of(new Turn("user", "text", "done", "hi", null, null, null, null)));
        when(store.stopRequested(any())).thenReturn(Optional.of(false), Optional.of(true));
        when(llm.stream(any(), any())).thenAnswer(call -> {
            var listener = call.<com.flowcortex.llm.api.LlmChatListener>getArgument(1);
            listener.onText("par");
            return listener.cancelled() ? new LlmChatOutcome.Cancelled() : finished();
        });
        when(store.finish(any(), eq("stopped"), any(), any())).thenReturn(1);
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        verify(store, timeout(WAIT_MS)).finish(job.assistantId(), "stopped", "par", null);
        verify(quota, never()).refund(any(), any());
    }

    @Test
    void aTurnPastItsDeadlineFailsAsTimeout() {
        alive();
        when(llm.stream(any(), any())).thenAnswer(call -> {
            var listener = call.<com.flowcortex.llm.api.LlmChatListener>getArgument(1);
            listener.onText("slow");
            return listener.cancelled() ? new LlmChatOutcome.Cancelled() : finished();
        });
        when(store.finish(any(), eq("failed"), any(), any())).thenReturn(1);
        TurnJob job = job(NOW.minusSeconds(1));

        runner(1, 1).start(job);

        verify(store, timeout(WAIT_MS)).finish(job.assistantId(), "failed", "slow", "{\"error\":\"timeout\"}");
    }

    @Test
    void aRowDeletedBeforeTheTurnStartsEndsQuietly() {
        when(store.stopRequested(any())).thenReturn(Optional.empty());
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        verify(telemetry, timeout(WAIT_MS)).turn(eq("gone"), eq("before_start"), anyInt(), anyInt(), anyLong());
        verify(store, never()).finish(any(), anyString(), any(), any());
        verify(events, never()).updated(any(), any());
    }

    @Test
    void aRowDeletedWhileCheckpointingEndsQuietlyWithoutTerminalWrite() {
        alive();
        when(store.checkpoint(any(), any())).thenReturn(0);
        when(llm.stream(any(), any())).thenAnswer(call -> {
            var listener = call.<com.flowcortex.llm.api.LlmChatListener>getArgument(1);
            listener.onText("x".repeat(TurnRunner.CHECKPOINT_CHARS));
            return listener.cancelled() ? new LlmChatOutcome.Cancelled() : finished();
        });
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        verify(telemetry, timeout(WAIT_MS)).turn(eq("gone"), eq("row_ended"), anyInt(), anyInt(), anyLong());
        verify(store, never()).finish(any(), anyString(), any(), any());
    }

    @Test
    void aLostTerminalWriteNeitherRefundsNorAnnounces() {
        alive();
        when(llm.stream(any(), any())).thenReturn(new LlmChatOutcome.Failed(LlmJsonResult.Kind.UPSTREAM));
        when(store.finish(any(), any(), any(), any())).thenReturn(0);
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        verify(telemetry, timeout(WAIT_MS)).turn(eq("superseded"), eq("failed"), anyInt(), anyInt(), anyLong());
        verify(quota, never()).refund(any(), any());
        verify(events, never()).updated(any(), any());
    }

    @Test
    void anUnexpectedErrorFailsTheTurnAsInternal() {
        alive();
        when(llm.stream(any(), any())).thenThrow(new IllegalStateException("boom"));
        when(store.finish(any(), eq("failed"), any(), any())).thenReturn(1);
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        verify(store, timeout(WAIT_MS)).finish(job.assistantId(), "failed", "", "{\"error\":\"internal\"}");
    }

    @Test
    void aFailingEventPublishNeverStopsTheTurn() {
        alive();
        org.mockito.Mockito.doThrow(new IllegalStateException("bus")).when(events).delta(any(), any(), anyInt(), any());
        when(llm.stream(any(), any())).thenAnswer(call -> {
            call.<com.flowcortex.llm.api.LlmChatListener>getArgument(1).onText("ok");
            return finished();
        });
        when(store.finish(any(), eq("done"), any(), any())).thenReturn(1);
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        verify(store, timeout(WAIT_MS)).finish(job.assistantId(), "done", "ok", null);
    }

    @Test
    void textAfterAToolRoundStartsANewParagraph() {
        alive();
        when(tools.call(any(), eq("find_workflows"), any())).thenReturn(new ToolResult("{}", false));
        when(llm.stream(any(), any())).thenAnswer(call -> {
            call.<com.flowcortex.llm.api.LlmChatListener>getArgument(1).onText("One");
            return new LlmChatOutcome.Finished("m", 1, 1,
                    List.of(new LlmChatOutcome.ToolCall("find_workflows", "{}", null)));
        }).thenAnswer(call -> {
            call.<com.flowcortex.llm.api.LlmChatListener>getArgument(1).onText("Two");
            return finished();
        });
        when(store.finish(any(), eq("done"), any(), any())).thenReturn(1);
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        verify(store, timeout(WAIT_MS)).finish(job.assistantId(), "done", "One\n\nTwo", null);
        verify(events, timeout(WAIT_MS)).delta(job.conversationId(), job.assistantId(), 3, "\n\nTwo");
    }

    @Test
    void theToolsGetTheLatestImagesOfTheWindowTheModelSees() {
        alive();
        when(tools.call(any(), eq("find_workflows"), any())).thenReturn(new ToolResult("{}", false));
        when(llm.stream(any(), any())).thenReturn(new LlmChatOutcome.Finished("m", 1, 1,
                List.of(new LlmChatOutcome.ToolCall("find_workflows", "{}", null))), finished());
        when(store.finish(any(), any(), any(), any())).thenReturn(1);
        TurnJob job = job(NOW.plusSeconds(60));
        List<Attachment> photos = List.of(new Attachment(UUID.randomUUID(), "a.png"),
                new Attachment(UUID.randomUUID(), "b.png"), new Attachment(UUID.randomUUID(), "c.png"));
        when(store.latestAttachments(job.conversationId(), job.userSeq(), ChatPromptBuilder.WINDOW)).thenReturn(
                JsonMapper.builder().build().writeValueAsString(Map.of("attachments", photos)));

        runner(1, 1).start(job);

        org.mockito.ArgumentCaptor<ToolContext> context = org.mockito.ArgumentCaptor.forClass(ToolContext.class);
        verify(tools, timeout(WAIT_MS)).call(context.capture(), eq("find_workflows"), any());
        assertThat(context.getValue().ownerId()).isEqualTo(job.ownerId());
        assertThat(context.getValue().conversationId()).isEqualTo(job.conversationId());
        assertThat(context.getValue().attachments()).isEqualTo(photos);
        assertThat(context.getValue().memberTexts()).containsExactly("hi");
    }

    /** A tool round whose call runs {@code during} against the turn and answers with {@code ending}. */
    private void draftingTurn(java.util.function.Consumer<ToolContext.ScriptTurn> during, ToolResult.Ending ending) {
        when(tools.call(any(), eq("find_workflows"), any())).thenAnswer(call -> {
            during.accept(call.<ToolContext>getArgument(0).turn());
            return new ToolResult("{}", false, ending);
        });
        when(llm.stream(any(), any())).thenReturn(new LlmChatOutcome.Finished("m", 1, 1,
                List.of(new LlmChatOutcome.ToolCall("find_workflows", "{}", null))), finished());
        when(store.finish(any(), anyString(), any(), any())).thenReturn(1);
    }

    @Test
    void theAnswerRowSaysAScriptIsBeingWrittenAndTheThreadIsTold() {
        alive();
        when(store.activity(any(), any())).thenReturn(1);
        draftingTurn(turn -> turn.writing(true), ToolResult.Ending.DRAFT_FAILED);
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        verify(store, timeout(WAIT_MS)).activity(job.assistantId(), "{\"activity\":\"video_script\"}");
        verify(events, timeout(WAIT_MS).times(2)).updated(job.conversationId(), job.assistantId());
    }

    @Test
    void aFailedDraftFailsTheTurnWithoutAskingTheModelAgainAndRefunds() {
        alive();
        draftingTurn(turn -> { }, ToolResult.Ending.DRAFT_FAILED);
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        verify(store, timeout(WAIT_MS)).finish(job.assistantId(), "failed", "", "{\"error\":\"video_script\"}");
        verify(quota, timeout(WAIT_MS)).refund(job.ownerId(), DAY);
        verify(llm, org.mockito.Mockito.times(1)).stream(any(), any());
    }

    @Test
    void aStopSeenWhileTheScriptIsWrittenEndsTheTurnAsStopped() {
        when(store.window(any(), anyInt(), anyInt())).thenReturn(
                List.of(new Turn("user", "text", "done", "hi", null, null, null, null)));
        // Read before the turn starts and before the call, then while the call is out.
        when(store.stopRequested(any())).thenReturn(Optional.of(false), Optional.of(false), Optional.of(true));
        java.util.concurrent.atomic.AtomicBoolean seen = new java.util.concurrent.atomic.AtomicBoolean();
        draftingTurn(turn -> seen.set(turn.stoppedNow()), ToolResult.Ending.STOPPED);
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        verify(store, timeout(WAIT_MS)).finish(job.assistantId(), "stopped", "", null);
        assertThat(seen).isTrue();
        verify(llm, org.mockito.Mockito.times(1)).stream(any(), any());
        verify(quota, never()).refund(any(), any());
    }

    @Test
    void aDeadlinePassedWhileTheScriptIsWrittenFailsTheTurnAsTimeout() {
        alive();
        clock = mock(Clock.class);
        when(clock.instant()).thenReturn(NOW);
        java.util.concurrent.atomic.AtomicBoolean seen = new java.util.concurrent.atomic.AtomicBoolean();
        draftingTurn(turn -> {
            when(clock.instant()).thenReturn(NOW.plusSeconds(120));
            seen.set(turn.stopped());
        }, ToolResult.Ending.STOPPED);
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        verify(store, timeout(WAIT_MS)).finish(job.assistantId(), "failed", "", "{\"error\":\"timeout\"}");
        assertThat(seen).isTrue();
    }

    private void cardOnlyTurn() {
        alive();
        when(tools.call(any(), eq("find_workflows"), any())).thenReturn(new ToolResult("{}", true));
        when(llm.stream(any(), any())).thenReturn(new LlmChatOutcome.Finished("m", 1, 1,
                List.of(new LlmChatOutcome.ToolCall("find_workflows", "{}", null))));
        when(store.finish(any(), anyString(), any(), any())).thenReturn(1);
    }

    @Test
    void aTurnThatEndsOnACardWithoutTextGetsTheFallbackLineInTheMembersLanguage() {
        cardOnlyTurn();
        when(messages.getMessage(eq("chat.turn.cardFallback"), any(), any(),
                eq(java.util.Locale.forLanguageTag("vi")))).thenReturn("Hay xem the");
        TurnJob job = new TurnJob(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, "vi", DAY,
                NOW.plusSeconds(60));

        runner(1, 1, 1).start(job);

        verify(store, timeout(WAIT_MS)).finish(job.assistantId(), "done", "Hay xem the", null);
        verify(events, timeout(WAIT_MS)).delta(job.conversationId(), job.assistantId(), 0, "Hay xem the");
    }

    @Test
    void aTurnThatEndsOnAScriptCardInvitesTheMemberToReadItNotToConfirmIt() {
        cardOnlyTurn();
        when(tools.call(any(), eq("find_workflows"), any())).thenAnswer(call -> {
            call.<ToolContext>getArgument(0).turn().writing(true);
            return new ToolResult("{}", true);
        });
        when(messages.getMessage(eq("chat.turn.scriptFallback"), any(), any(), any())).thenReturn("Read it");
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1, 1).start(job);

        verify(store, timeout(WAIT_MS)).finish(job.assistantId(), "done", "Read it", null);
    }

    @Test
    void aCardTurnWithTheModelsOwnTextKeepsItAndGetsNoFallbackLine() {
        alive();
        when(tools.call(any(), eq("find_workflows"), any())).thenReturn(new ToolResult("{}", true));
        when(llm.stream(any(), any())).thenAnswer(call -> {
            call.<com.flowcortex.llm.api.LlmChatListener>getArgument(1).onText("Here you go");
            return new LlmChatOutcome.Finished("m", 1, 1,
                    List.of(new LlmChatOutcome.ToolCall("find_workflows", "{}", null)));
        }).thenReturn(finished());
        when(store.finish(any(), anyString(), any(), any())).thenReturn(1);
        when(messages.getMessage(eq("chat.turn.cardFallback"), any(), any(), any())).thenReturn("fallback");
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1, 1).start(job);

        verify(store, timeout(WAIT_MS)).finish(job.assistantId(), "done", "Here you go", null);
    }

    private void turnThatAlwaysCallsATool() {
        alive();
        when(tools.call(any(), eq("find_workflows"), any())).thenReturn(new ToolResult("{}", false));
        when(llm.stream(any(), any())).thenAnswer(call -> {
            call.<com.flowcortex.llm.api.LlmChatListener>getArgument(1).onText("x");
            return new LlmChatOutcome.Finished("m", 1, 1,
                    List.of(new LlmChatOutcome.ToolCall("find_workflows", "{}", null)));
        });
        when(store.finish(any(), anyString(), any(), any())).thenReturn(1);
    }

    @Test
    void theToolRoundCapIsTheLowerOfTheProfileAndTheConfiguration() {
        turnThatAlwaysCallsATool();
        TurnJob lowerProfile = job(NOW.plusSeconds(60));
        runner(1, 1, 2).start(lowerProfile);
        verify(store, timeout(WAIT_MS)).finish(eq(lowerProfile.assistantId()), anyString(), any(), any());
        verify(llm, org.mockito.Mockito.times(3)).stream(any(), any());

        org.mockito.Mockito.clearInvocations(llm);
        TurnJob lowerConfig = job(NOW.plusSeconds(60));
        runner.shutdown();
        runner(1, 1, 6).start(lowerConfig);
        verify(store, timeout(WAIT_MS)).finish(eq(lowerConfig.assistantId()), anyString(), any(), any());
        verify(llm, org.mockito.Mockito.times(5)).stream(any(), any());
    }

    @Test
    void aWinningTerminalWriteCallsTurnEndedWithItsStatusAndALostOneDoesNot() {
        TurnJob done = job(NOW.plusSeconds(60));
        TurnJob failed = job(NOW.plusSeconds(60));
        TurnJob stopped = job(NOW.plusSeconds(60));
        TurnJob lost = job(NOW.plusSeconds(60));
        for (TurnJob job : List.of(done, failed, lost)) {
            when(store.stopRequested(job.assistantId())).thenReturn(Optional.of(false));
        }
        when(store.stopRequested(stopped.assistantId())).thenReturn(Optional.of(false), Optional.of(true));
        when(store.window(any(), anyInt(), anyInt())).thenReturn(
                List.of(new Turn("user", "text", "done", "hi", null, null, null, null)));
        when(llm.stream(any(), any())).thenAnswer(call -> {
            call.<com.flowcortex.llm.api.LlmChatListener>getArgument(1).onText("ok");
            return finished();
        }).thenReturn(new LlmChatOutcome.Failed(LlmJsonResult.Kind.UPSTREAM)).thenAnswer(call -> {
            var listener = call.<com.flowcortex.llm.api.LlmChatListener>getArgument(1);
            listener.onText("par");
            return listener.cancelled() ? new LlmChatOutcome.Cancelled() : finished();
        }).thenReturn(new LlmChatOutcome.Failed(LlmJsonResult.Kind.UPSTREAM));
        when(store.finish(any(), anyString(), any(), any())).thenReturn(1);
        when(store.finish(eq(lost.assistantId()), anyString(), any(), any())).thenReturn(0);

        TurnRunner started = runner(1, 4);
        started.start(done);
        started.start(failed);
        started.start(stopped);
        started.start(lost);

        verify(memoryDue, timeout(WAIT_MS)).turnEnded(done.conversationId(), "done", NOW);
        verify(memoryDue, timeout(WAIT_MS)).turnEnded(failed.conversationId(), "failed", NOW);
        verify(memoryDue, timeout(WAIT_MS)).turnEnded(stopped.conversationId(), "stopped", NOW);
        verify(telemetry, timeout(WAIT_MS)).turn(eq("superseded"), eq("failed"), anyInt(), anyInt(), anyLong());
        verify(memoryDue, never()).turnEnded(eq(lost.conversationId()), anyString(), any());
    }

    /** What the ledger was given for the job once its turn ended. */
    private TurnUsage recorded(TurnJob job, String outcome, String errorCode) {
        org.mockito.ArgumentCaptor<TurnUsage> usage = org.mockito.ArgumentCaptor.forClass(TurnUsage.class);
        verify(usageLedger, timeout(WAIT_MS)).record(eq(job), eq(outcome), eq(errorCode), usage.capture());
        return usage.getValue();
    }

    @Test
    void theUsageOfATurnIsTheSumOfEveryToolRound() {
        alive();
        when(tools.call(any(), eq("find_workflows"), any())).thenReturn(new ToolResult("{}", false));
        LlmChatOutcome.Finished asksForATool = new LlmChatOutcome.Finished("m", 100, 10,
                List.of(new LlmChatOutcome.ToolCall("find_workflows", "{}", null)));
        when(llm.stream(any(), any())).thenReturn(asksForATool, asksForATool).thenAnswer(call -> {
            call.<com.flowcortex.llm.api.LlmChatListener>getArgument(1).onText("Two");
            return finished();
        });
        when(store.finish(any(), eq("done"), any(), any())).thenReturn(1);
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        TurnUsage usage = recorded(job, "done", null);
        assertThat(usage.inputTokens()).isEqualTo(205);
        assertThat(usage.outputTokens()).isEqualTo(23);
        assertThat(usage.state()).isEqualTo(TurnUsage.State.KNOWN);
    }

    @Test
    void aFailureAfterACountedRoundIsPartialAndAFailureWithNoCountIsUnknown() {
        alive();
        when(tools.call(any(), eq("find_workflows"), any())).thenReturn(new ToolResult("{}", false));
        when(llm.stream(any(), any())).thenReturn(
                new LlmChatOutcome.Finished("m", 100, 10,
                        List.of(new LlmChatOutcome.ToolCall("find_workflows", "{}", null))),
                new LlmChatOutcome.Failed(LlmJsonResult.Kind.TIMEOUT),
                new LlmChatOutcome.Failed(LlmJsonResult.Kind.UPSTREAM));
        when(store.finish(any(), eq("failed"), any(), any())).thenReturn(1);
        TurnJob partial = job(NOW.plusSeconds(60));
        TurnJob unknown = job(NOW.plusSeconds(60));

        TurnRunner started = runner(1, 2);
        started.start(partial);
        started.start(unknown);

        TurnUsage lowerBound = recorded(partial, "failed", "timeout");
        assertThat(lowerBound.state()).isEqualTo(TurnUsage.State.PARTIAL);
        assertThat(lowerBound.inputTokens()).isEqualTo(100);
        assertThat(recorded(unknown, "failed", "upstream").state()).isEqualTo(TurnUsage.State.UNKNOWN);
    }

    @Test
    void aStoppedTurnKeepsTheCountSeenSoFarAsPartialAndABlockedOneItsFinalCount() {
        when(store.window(any(), anyInt(), anyInt())).thenReturn(
                List.of(new Turn("user", "text", "done", "hi", null, null, null, null)));
        when(store.stopRequested(any())).thenReturn(Optional.of(false));
        when(llm.stream(any(), any())).thenReturn(
                new LlmChatOutcome.Cancelled(new LlmChatOutcome.Usage(40, 6)),
                new LlmChatOutcome.Blocked("SAFETY", new LlmChatOutcome.Usage(30, 0)));
        when(store.finish(any(), any(), any(), any())).thenReturn(1);
        TurnJob stopped = job(NOW.plusSeconds(60));
        TurnJob blocked = job(NOW.plusSeconds(60));

        TurnRunner started = runner(1, 2);
        started.start(stopped);
        started.start(blocked);

        assertThat(recorded(stopped, "stopped", null).state()).isEqualTo(TurnUsage.State.PARTIAL);
        assertThat(recorded(blocked, "failed", "blocked").state()).isEqualTo(TurnUsage.State.KNOWN);
    }

    @Test
    void aTurnTheSweeperEndedFirstIsStillRecordedAsDiscarded() {
        alive();
        when(llm.stream(any(), any())).thenReturn(finished());
        when(store.finish(any(), any(), any(), any())).thenReturn(0);
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        assertThat(recorded(job, "discarded", null).inputTokens()).isEqualTo(5);
    }

    @Test
    void aTurnEndedHookThatThrowsNeverFailsTheTurn() {
        alive();
        when(llm.stream(any(), any())).thenAnswer(call -> {
            call.<com.flowcortex.llm.api.LlmChatListener>getArgument(1).onText("ok");
            return finished();
        });
        when(store.finish(any(), eq("done"), any(), any())).thenReturn(1);
        org.mockito.Mockito.doThrow(new IllegalStateException("db")).when(memoryDue).turnEnded(any(), any(), any());
        TurnJob job = job(NOW.plusSeconds(60));

        runner(1, 1).start(job);

        verify(telemetry, timeout(WAIT_MS)).turn(eq("done"), eq("none"), anyInt(), anyInt(), anyLong());
        verify(events).updated(job.conversationId(), job.assistantId());
        verify(store, never()).finish(job.assistantId(), "failed", "", "{\"error\":\"internal\"}");
    }

    @Test
    void theMemberBlockOfTheConversationReachesTheRequest() {
        alive();
        TurnJob job = job(NOW.plusSeconds(60));
        when(memberContext.block(job.ownerId(), job.conversationId())).thenReturn("- Industry: Marketing");
        when(llm.stream(any(), any())).thenReturn(finished());
        when(store.finish(any(), any(), any(), any())).thenReturn(1);

        runner(1, 1).start(job);

        org.mockito.ArgumentCaptor<com.flowcortex.llm.api.LlmChatRequest> sent =
                org.mockito.ArgumentCaptor.forClass(com.flowcortex.llm.api.LlmChatRequest.class);
        verify(llm, timeout(WAIT_MS)).stream(sent.capture(), any());
        assertThat(sent.getValue().systemInstruction())
                .isEqualTo(ChatPromptBuilder.instruction("en", "- Industry: Marketing"));
    }

    @Test
    void aMemberBlockThatThrowsStillStreamsTheAnswerWithAnEmptyBlock() {
        alive();
        TurnJob job = job(NOW.plusSeconds(60));
        when(memberContext.block(any(), any())).thenThrow(new IllegalStateException("onboarding"));
        when(llm.stream(any(), any())).thenAnswer(call -> {
            call.<com.flowcortex.llm.api.LlmChatListener>getArgument(1).onText("ok");
            return finished();
        });
        when(store.finish(any(), eq("done"), any(), any())).thenReturn(1);

        runner(1, 1).start(job);

        verify(store, timeout(WAIT_MS)).finish(job.assistantId(), "done", "ok", null);
        org.mockito.ArgumentCaptor<com.flowcortex.llm.api.LlmChatRequest> sent =
                org.mockito.ArgumentCaptor.forClass(com.flowcortex.llm.api.LlmChatRequest.class);
        verify(llm).stream(sent.capture(), any());
        assertThat(sent.getValue().systemInstruction()).isEqualTo(ChatPromptBuilder.instruction("en", ""));
    }

    @Test
    void aFullPoolFailsTheExtraTurnAtOnceAsBusyAndReportsNotIdleWhileWorking() throws Exception {
        alive();
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch running = new CountDownLatch(1);
        when(llm.stream(any(), any())).thenAnswer(call -> {
            running.countDown();
            release.await(WAIT_MS, TimeUnit.MILLISECONDS);
            return new LlmChatOutcome.Cancelled();
        });
        when(store.finish(any(), any(), any(), any())).thenReturn(1);
        TurnRunner started = runner(1, 1);
        TurnJob busy = job(NOW.plusSeconds(60));
        TurnJob queued = job(NOW.plusSeconds(60));
        TurnJob rejected = job(NOW.plusSeconds(60));

        started.start(busy);
        assertThat(running.await(WAIT_MS, TimeUnit.MILLISECONDS)).isTrue();
        started.start(queued);
        started.start(rejected);

        assertThat(started.idle()).isFalse();
        verify(store, timeout(WAIT_MS)).finish(rejected.assistantId(), "failed", "", "{\"error\":\"busy\"}");
        verify(quota, timeout(WAIT_MS)).refund(rejected.ownerId(), DAY);
        release.countDown();
    }
}
