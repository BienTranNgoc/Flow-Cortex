package com.flowcortex.chat.cards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.cards.CardService.Edits;
import com.flowcortex.chat.conversation.ConversationStore.StoredMessage;
import com.flowcortex.chat.turn.ChatEvents;
import com.flowcortex.chat.web.ChatProblemException;
import com.flowcortex.workflow.api.ProductVideoRuns;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import com.flowcortex.workflow.api.WorkflowEstimates;
import com.flowcortex.workflow.api.WorkflowRunService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What confirming a card checks before it starts a run: expiry and price. */
class CardServiceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    private static final Edits NO_EDITS = new Edits(false, null, null);

    private final CardStore cards = mock(CardStore.class);
    private final WorkflowRunService runs = mock(WorkflowRunService.class);
    private final WorkflowEstimates estimates = mock(WorkflowEstimates.class);
    private final ChatEvents events = mock(ChatEvents.class);
    private final CardService service = new CardService(cards, runs, mock(ProductVideoRuns.class), estimates, events,
            JSON, Clock.fixed(NOW, ZoneOffset.UTC), mock(PlatformTransactionManager.class));

    private final UUID owner = UUID.randomUUID();
    private final UUID conversation = UUID.randomUUID();
    private final UUID message = UUID.randomUUID();
    private final UUID workflow = UUID.randomUUID();
    private final UUID runId = UUID.randomUUID();

    private String payload(String state, String extra) {
        return "{\"type\":\"run\",\"workflowId\":\"" + workflow + "\",\"workflowName\":\"Echo\",\"uploads\":[],"
                + "\"input\":\"hi\",\"state\":\"" + state + "\",\"runId\":" + ("started".equals(state)
                        ? "\"" + runId + "\"" : "null") + extra + "}";
    }

    private void storedCard(String payload) {
        StoredMessage stored = new StoredMessage(message, 3, "assistant", "card", null, payload, "done", NOW);
        when(cards.conversationOwned(owner, conversation)).thenReturn(true);
        when(cards.card(conversation, message)).thenReturn(Optional.of(stored));
    }

    private void runWillStart() {
        when(runs.startRun(eq(owner), eq(workflow), eq("hi"), isNull(), isNull(), isNull(), anyBoolean(),
                anyString())).thenReturn(new RunView(runId, workflow, owner, "running", "hi", null, NOW, null,
                        List.of()));
        when(cards.markStarted(eq(message), eq(runId), anyString())).thenReturn(1);
        when(cards.append(eq(owner), eq(conversation), eq("run"), anyString())).thenReturn(Optional.of(
                new StoredMessage(UUID.randomUUID(), 4, "assistant", "run", null, "{}", "done", NOW)));
    }

    private static WorkflowEstimateView estimate(long total) {
        return new WorkflowEstimateView(total, List.of(
                new WorkflowEstimateView.Line(UUID.randomUUID(), 1, "render_video", total)));
    }

    private ChatProblemException refusal() {
        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(
                () -> service.confirm(owner, conversation, message, NO_EDITS));
        assertThat(thrown).isInstanceOf(ChatProblemException.class);
        return (ChatProblemException) thrown;
    }

    private void assertNoRunStarted() {
        verify(runs, never()).startRun(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
        verify(cards, never()).markStarted(any(), any(), any());
    }

    @Test
    void aCardPastItsExpiryAnswers409ExpiredAndStartsNothing() {
        storedCard(payload("pending", ",\"expiresAt\":\"2026-12-07T09:59:59Z\",\"estimate\":{\"totalCredits\":12}"));

        ChatProblemException problem = refusal();

        assertThat(problem.status()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(problem.code()).isEqualTo("chat-card-expired");
        assertNoRunStarted();
        verify(estimates, never()).estimateOf(any(), any());
    }

    @Test
    void aCardIsExpiredAtTheInstantItsExpiryIsReached() {
        storedCard(payload("pending", ",\"expiresAt\":\"2026-12-07T10:00:00Z\""));

        assertThat(refusal().code()).isEqualTo("chat-card-expired");
        assertNoRunStarted();
    }

    @Test
    void aRepricedCardAnswers409EstimateChangedWithTheNewPriceStoresItAndStartsNothing() {
        storedCard(payload("pending", ",\"expiresAt\":\"2026-12-07T10:20:00Z\",\"estimatedCredits\":12,"
                + "\"estimate\":{\"totalCredits\":12,\"steps\":[]}"));
        when(estimates.estimateOf(owner, workflow)).thenReturn(estimate(15));
        when(cards.amendOpen(eq(message), anyString())).thenReturn(1);

        ChatProblemException problem = refusal();

        assertThat(problem.status()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(problem.code()).isEqualTo("chat-card-estimate-changed");
        assertThat(problem.properties()).containsKey("estimate");
        @SuppressWarnings("unchecked")
        Map<String, Object> shown = (Map<String, Object>) problem.properties().get("estimate");
        assertThat(shown).containsEntry("totalCredits", 15L);
        assertThat((List<?>) shown.get("steps")).hasSize(1);
        ArgumentCaptor<String> patch = ArgumentCaptor.forClass(String.class);
        verify(cards).amendOpen(eq(message), patch.capture());
        JsonNode stored = JSON.readTree(patch.getValue());
        assertThat(stored.path("estimate").path("totalCredits").asLong()).isEqualTo(15);
        assertThat(stored.path("estimatedCredits").asLong()).isEqualTo(15);
        verify(events).updated(conversation, message);
        assertNoRunStarted();
    }

    @Test
    void theNextConfirmAfterARepriceStartsTheRunAtTheStoredNewPrice() {
        storedCard(payload("pending", ",\"expiresAt\":\"2026-12-07T10:20:00Z\","
                + "\"estimate\":{\"totalCredits\":15,\"steps\":[]}"));
        when(estimates.estimateOf(owner, workflow)).thenReturn(estimate(15));
        runWillStart();

        CardService.Confirmation confirmation = service.confirm(owner, conversation, message, NO_EDITS);

        assertThat(confirmation.runId()).isEqualTo(runId);
        verify(cards, never()).amendOpen(any(), any());
    }

    @Test
    void aCardWithoutEstimateOrExpiryConfirmsAsBeforeWithoutReadingTheEstimate() {
        storedCard(payload("pending", ""));
        runWillStart();

        CardService.Confirmation confirmation = service.confirm(owner, conversation, message, NO_EDITS);

        assertThat(confirmation.runId()).isEqualTo(runId);
        verify(estimates, never()).estimateOf(any(), any());
        verify(runs).startRun(eq(owner), eq(workflow), eq("hi"), isNull(), isNull(), isNull(), eq(false),
                eq("chat-card:" + message));
    }

    @Test
    void anEstimateThatCannotBeReadNowDoesNotBlockTheConfirm() {
        storedCard(payload("pending", ",\"expiresAt\":\"2026-12-07T10:20:00Z\","
                + "\"estimate\":{\"totalCredits\":12,\"steps\":[]}"));
        when(estimates.estimateOf(owner, workflow)).thenThrow(new IllegalStateException("down"));
        runWillStart();

        assertThat(service.confirm(owner, conversation, message, NO_EDITS).runId()).isEqualTo(runId);
    }

    @Test
    void aSecondConfirmOfAStartedCardReturnsItsRunEvenWhenTheCardHasExpiredSince() {
        storedCard(payload("started", ",\"expiresAt\":\"2026-12-07T09:00:00Z\",\"estimate\":{\"totalCredits\":12}"));

        CardService.Confirmation again = service.confirm(owner, conversation, message, NO_EDITS);

        assertThat(again.runId()).isEqualTo(runId);
        assertNoRunStarted();
        verify(estimates, never()).estimateOf(any(), any());
    }

    @Test
    void aCardOfAnotherMemberStaysNotFound() {
        when(cards.conversationOwned(owner, conversation)).thenReturn(false);

        assertThatThrownBy(() -> service.confirm(owner, conversation, message, NO_EDITS))
                .isInstanceOfSatisfying(ChatProblemException.class,
                        problem -> assertThat(problem.status()).isEqualTo(HttpStatus.NOT_FOUND));
    }
}
