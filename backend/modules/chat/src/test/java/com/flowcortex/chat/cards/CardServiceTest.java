package com.flowcortex.chat.cards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.cards.CardService.Edits;
import com.flowcortex.chat.conversation.ConversationStore.StoredMessage;
import com.flowcortex.chat.turn.ChatEvents;
import com.flowcortex.chat.web.ChatProblemException;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.workflow.api.AdVideoDraft;
import com.flowcortex.workflow.api.AdVideoRuns;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.api.ComposedVideoPlan;
import com.flowcortex.workflow.api.ComposedVideos;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import com.flowcortex.workflow.api.WorkflowEstimates;
import com.flowcortex.workflow.api.WorkflowRunService;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What confirming a card checks before it starts a run: expiry and price. */
class CardServiceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    private static final Edits NO_EDITS = new Edits(false, null, null, null, null);

    private final CardStore cards = mock(CardStore.class);
    private final WorkflowRunService runs = mock(WorkflowRunService.class);
    private final AdVideoRuns adVideoRuns = mock(AdVideoRuns.class);
    private final WorkflowEstimates estimates = mock(WorkflowEstimates.class);
    private final ChatEvents events = mock(ChatEvents.class);
    private final ComposedVideos videos = mock(ComposedVideos.class);
    private final CardService service = new CardService(cards, runs, adVideoRuns, videos, estimates, events,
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
        when(cards.amendOpen(eq(message), anyString())).thenReturn(1);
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

    private static String adVideoCard(UUID workflowId, String state) {
        return "{\"type\":\"ad_video\",\"workflowId\":\"" + workflowId + "\"," + state
                + ",\"uploads\":[{\"uploadId\":\"" + UUID.randomUUID() + "\",\"fileName\":\"a.png\"}],"
                + "\"adVideo\":{\"productName\":\"Lamp\",\"description\":\"A desk lamp\"},"
                + "\"expiresAt\":\"2026-12-07T10:20:00Z\",\"estimate\":{\"totalCredits\":12,\"steps\":[]}}";
    }

    @Test
    void aStoredMcVideoCardIsRefusedBeforeAnythingIsPricedStoredOrStarted() {
        storedCard(adVideoCard(AdVideoWorkflow.MC_ID, "\"state\":\"pending\""));

        ChatProblemException problem = refusal();

        assertThat(problem.status()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(problem.code()).isEqualTo("chat-card-expired");
        assertNoRunStarted();
        verify(adVideoRuns, never()).start(any(), any(), any(), anyBoolean(), any());
        verify(estimates, never()).estimateOf(any(), any());
        verify(cards, never()).amendOpen(any(), any());
    }

    @Test
    void anMcVideoCardThatAlreadyStartedStillAnswersItsRun() {
        storedCard(adVideoCard(AdVideoWorkflow.MC_ID, "\"state\":\"started\",\"runId\":\"" + runId + "\""));

        assertThat(service.confirm(owner, conversation, message, NO_EDITS).runId()).isEqualTo(runId);
        verify(adVideoRuns, never()).start(any(), any(), any(), anyBoolean(), any());
    }

    @Test
    void aShowroomVideoCardStillStartsItsRun() {
        storedCard(adVideoCard(AdVideoWorkflow.ID, "\"state\":\"pending\""));
        when(estimates.estimateOf(owner, AdVideoWorkflow.ID)).thenReturn(estimate(12));
        when(adVideoRuns.start(eq(owner), any(AdVideoDraft.class), anyList(), eq(false),
                eq("chat-card:" + message))).thenReturn(new RunView(runId, AdVideoWorkflow.ID, owner, "running", null,
                        null, NOW, null, List.of()));

        assertThat(service.confirm(owner, conversation, message, NO_EDITS).runId()).isEqualTo(runId);
    }

    @Test
    void aRepricedCardAnswers409EstimateChangedWithTheNewPriceStoresItAndStartsNothing() {
        storedCard(payload("pending", ",\"expiresAt\":\"2026-12-07T10:20:00Z\",\"estimatedCredits\":12,"
                + "\"estimate\":{\"totalCredits\":12,\"steps\":[]}"));
        when(estimates.estimateOf(owner, workflow)).thenReturn(estimate(15));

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
        verify(cards).amendOpen(message, "{}");
    }

    @Test
    void aCardReplacedAfterItWasReadStartsNoRun() {
        storedCard(payload("pending", ""));
        Optional<StoredMessage> read = cards.card(conversation, message);
        when(cards.card(conversation, message)).thenReturn(read, Optional.empty());
        when(cards.amendOpen(message, "{}")).thenReturn(0);

        assertThat(refusal().code()).isEqualTo("chat-message-not-found");
        assertNoRunStarted();
    }

    @Test
    void aCardReplacedAfterItsRunBeganAnswersThatRunAndAppendsNothing() {
        storedCard(payload("pending", ""));
        Optional<StoredMessage> read = cards.card(conversation, message);
        when(cards.card(conversation, message)).thenReturn(read, Optional.empty());
        runWillStart();
        when(cards.markStarted(eq(message), eq(runId), anyString())).thenReturn(0);

        CardService.Confirmation confirmation = service.confirm(owner, conversation, message, NO_EDITS);

        assertThat(confirmation).isEqualTo(new CardService.Confirmation(runId, read.orElseThrow()));
        InOrder order = inOrder(cards);
        order.verify(cards).lockConversation(conversation);
        order.verify(cards).markStarted(any(), any(), any());
        verify(cards, never()).append(any(), any(), any(), any());
        verify(events, never()).updated(any(), any());
    }

    @Test
    void aCardOfAnInputFormStartsWithItsAnswersAndNeverAsText() {
        storedCard(payload("pending", ",\"values\":{\"topic\":\"Tea\"}"));
        runWillStart();
        when(runs.startRun(eq(owner), eq(workflow), eq(Map.of("topic", "Tea")), isNull(), anyBoolean(), anyString()))
                .thenReturn(new RunView(runId, workflow, owner, "running", "Tea", null, NOW, null, List.of()));

        assertThat(service.confirm(owner, conversation, message, NO_EDITS).runId()).isEqualTo(runId);
        verify(runs, never()).startRun(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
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

    @Test
    void missingCardOrInvalidJsonPayloadFailsAsExpected() {
        when(cards.conversationOwned(owner, conversation)).thenReturn(true);
        when(cards.card(conversation, message)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.confirm(owner, conversation, message, NO_EDITS))
                .isInstanceOfSatisfying(ChatProblemException.class,
                        e -> assertThat(e.code()).isEqualTo("chat-message-not-found"));

        storedCard("{not-json");
        assertThatThrownBy(() -> service.confirm(owner, conversation, message, NO_EDITS))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void adVideoCardWithEditsAmendsStartsAdVideoRunAndHandlesRaceLost() {
        UUID upload1 = UUID.randomUUID();
        UUID upload2 = UUID.randomUUID();
        String adPayload = "{\"type\":\"ad_video\",\"workflowId\":\"" + workflow + "\",\"state\":\"pending\","
                + "\"uploads\":[{\"uploadId\":\"" + upload1 + "\",\"fileName\":\"a.png\",\"contentType\":\"image/png\"}],"
                + "\"adVideo\":{\"productName\":\"Old\",\"description\":\"Old desc\",\"cta\":\"Buy\","
                + "\"price\":\"100k\",\"promotion\":\"10%\"}}";
        storedCard(adPayload);
        when(cards.amendOpen(eq(message), anyString())).thenReturn(1);
        when(adVideoRuns.start(eq(owner), any(AdVideoDraft.class), eq(List.of(upload2)), eq(true),
                eq("chat-card:" + message))).thenReturn(new RunView(runId, workflow, owner, "running", null, null,
                        NOW, null, List.of()));
        when(cards.markStarted(eq(message), eq(runId), anyString())).thenReturn(1);
        when(cards.append(eq(owner), eq(conversation), eq("run"), anyString())).thenReturn(Optional.of(
                new StoredMessage(UUID.randomUUID(), 4, "assistant", "run", null, "{}", "done", NOW)));

        Edits edits = new Edits(true,
                new ProductFields("New Prod", "New Desc", "Shop", "200k", "20%"),
                List.of(new Attachment(upload2, "b.png")), null, null);
        CardService.Confirmation result = service.confirm(owner, conversation, message, edits);

        assertThat(result.runId()).isEqualTo(runId);
        verify(adVideoRuns).start(eq(owner), any(AdVideoDraft.class), eq(List.of(upload2)), eq(true),
                eq("chat-card:" + message));

        // When amendOpen returns 0, a concurrent confirm already started the card
        StoredMessage alreadyStarted = new StoredMessage(message, 3, "assistant", "card", null,
                payload("started", ""), "done", NOW);
        when(cards.card(conversation, message)).thenReturn(
                Optional.of(new StoredMessage(message, 3, "assistant", "card", null, adPayload, "done", NOW)),
                Optional.of(alreadyStarted));
        when(cards.amendOpen(eq(message), anyString())).thenReturn(0);

        assertThat(service.confirm(owner, conversation, message, edits).runId()).isEqualTo(runId);
    }

    @Test
    void imageRunCardStartsWithUploadIdsAndHandlesUploadRejectedAndPublishError() {
        UUID upload1 = UUID.randomUUID();
        String imgPayload = "{\"type\":\"run\",\"workflowId\":\"" + workflow + "\",\"state\":\"pending\","
                + "\"uploads\":[{\"uploadId\":\"" + upload1 + "\",\"fileName\":\"pic.png\",\"contentType\":\"image/png\"}]}";
        storedCard(imgPayload);
        when(runs.startRun(eq(owner), eq(workflow), isNull(), isNull(), eq(List.of(upload1)), eq("pic.png"),
                eq(false), eq("chat-card:" + message)))
                .thenReturn(new RunView(runId, workflow, owner, "running", null, null, NOW, null, List.of()));
        when(cards.markStarted(eq(message), eq(runId), anyString())).thenReturn(1);
        when(cards.append(eq(owner), eq(conversation), eq("run"), anyString())).thenReturn(Optional.of(
                new StoredMessage(UUID.randomUUID(), 4, "assistant", "run", null, "{}", "done", NOW)));
        doThrow(new RuntimeException("realtime down")).when(events).updated(any(), any());

        assertThat(service.confirm(owner, conversation, message, NO_EDITS).runId()).isEqualTo(runId);

        // When markStarted returns 0 (race lost during recording), nothing is appended or announced
        when(cards.markStarted(eq(message), eq(runId), anyString())).thenReturn(0);
        assertThat(service.confirm(owner, conversation, message, NO_EDITS).runId()).isEqualTo(runId);

        // When the upload is gone, card is marked images-expired
        when(runs.startRun(eq(owner), eq(workflow), isNull(), isNull(), eq(List.of(upload1)), eq("pic.png"),
                eq(false), eq("chat-card:" + message)))
                .thenThrow(new UploadRejectedException("uploadIds", new LocalizedMessage("upload.again")));
        when(cards.markImagesExpired(message)).thenReturn(1, 0);

        assertThat(refusal().code()).isEqualTo("chat-card-images-expired");
        assertThat(refusal().code()).isEqualTo("chat-card-images-expired");
    }

    @Test
    void anImageRefusedForItsContentAnswersInvalidWithTheReasonAndKeepsTheCardState() {
        UUID upload = UUID.randomUUID();
        storedCard("{\"type\":\"run\",\"workflowId\":\"" + workflow + "\",\"state\":\"pending\","
                + "\"uploads\":[{\"uploadId\":\"" + upload + "\",\"fileName\":\"pic.png\","
                + "\"contentType\":\"image/png\"}]}");
        LocalizedMessage reason = new LocalizedMessage("upload.invalidImage", ".jpg, .jpeg, .png, .webp");
        when(runs.startRun(eq(owner), eq(workflow), isNull(), isNull(), eq(List.of(upload)), eq("pic.png"),
                eq(false), eq("chat-card:" + message)))
                .thenThrow(new UploadRejectedException("uploadIds", reason));

        ChatProblemException problem = refusal();

        assertThat(problem.status()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(problem.code()).isEqualTo("chat-card-invalid");
        assertThat(problem.fieldErrors()).containsOnlyKeys("attachments").containsEntry("attachments", reason);
        verify(cards, never()).markImagesExpired(any());
    }

    @Test
    void validationErrorsCoverInvalidAttachmentsDraftFieldsAndStartViolations() {
        UUID upload1 = UUID.randomUUID();
        String adPayload = "{\"type\":\"ad_video\",\"workflowId\":\"" + workflow + "\",\"state\":\"pending\","
                + "\"uploads\":[{\"uploadId\":\"" + upload1 + "\",\"fileName\":\"a.png\",\"contentType\":\"image/png\"}],"
                + "\"adVideo\":{\"productName\":\"Prod\",\"description\":\"Desc\"}}";
        storedCard(adPayload);

        Edits badEdits = new Edits(false,
                new ProductFields(" ", "", "   ", "   ", "   "),
                List.of(), null, null);
        ChatProblemException bad = (ChatProblemException) org.assertj.core.api.Assertions.catchThrowable(
                () -> service.confirm(owner, conversation, message, badEdits));
        assertThat(bad.code()).isEqualTo("chat-card-invalid");
        assertThat(bad.fieldErrors()).containsKeys("attachments", "productName", "description", "cta", "price",
                "promotion");

        // Non-video image card with invalid attachments (too many / empty)
        String imgPayload = "{\"type\":\"run\",\"workflowId\":\"" + workflow + "\",\"state\":\"pending\","
                + "\"uploads\":[{\"uploadId\":\"" + upload1 + "\",\"fileName\":\"a.png\",\"contentType\":\"image/png\"}]}";
        storedCard(imgPayload);
        ChatProblemException badImg = (ChatProblemException) org.assertj.core.api.Assertions.catchThrowable(
                () -> service.confirm(owner, conversation, message,
                        new Edits(false, null, List.of(), null, null)));
        assertThat(badImg.fieldErrors()).containsOnlyKeys("attachments");

        // ConstraintViolationException thrown by adVideoRuns.start with unknown path and empty violations
        storedCard(adPayload);
        ConstraintViolation<?> uploadViolation = mockViolation("uploadIds");
        ConstraintViolation<?> unknownViolation = mockViolation("somethingElse");
        ConstraintViolationException withViolations = new ConstraintViolationException(
                Set.of(uploadViolation, unknownViolation));
        ConstraintViolationException noViolations = new ConstraintViolationException(Set.of());
        when(adVideoRuns.start(eq(owner), any(AdVideoDraft.class), anyList(), eq(false), anyString()))
                .thenThrow(withViolations)
                .thenThrow(noViolations);

        ChatProblemException fromStart = refusal();
        assertThat(fromStart.fieldErrors()).containsKeys("attachments", "somethingElse");

        ChatProblemException emptyViolations = refusal();
        assertThat(emptyViolations.fieldErrors()).containsOnlyKeys("card");
    }

    private static final UUID SCENE_PHOTO = UUID.randomUUID();
    private static final ComposedVideoPlan PLAN = ComposedVideoPlan.of("Quán", ComposedVideoPlan.Audio.NONE,
            List.of(new ComposedVideoPlan.Scene("", SCENE_PHOTO, null)));

    private static String script(String state, String extra) {
        return "{\"type\":\"video_script\",\"state\":\"" + state + "\",\"version\":1,\"revision\":2,"
                + "\"title\":\"Quán\",\"titleByAssistant\":true,\"audio\":\"NONE\",\"audioByAssistant\":true,"
                + "\"photos\":[{\"uploadId\":\"" + SCENE_PHOTO + "\",\"fileName\":\"a.png\"}],\"scenes\":[{\"id\":\"s1\","
                + "\"narration\":\"Mở cửa\",\"source\":\"photo\",\"uploadId\":\"" + SCENE_PHOTO
                + "\",\"picture\":\"\"}],\"assumptions\":[],\"notes\":[]" + extra + "}";
    }

    private void openScript() {
        storedCard(script("pending", ""));
        when(cards.claimScript(message, 2)).thenReturn(1);
    }

    private static Edits agreed(Integer revision, Long credits) {
        return new Edits(false, null, null, revision, credits);
    }

    private ChatProblemException scriptRefusal(Edits edits) {
        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(
                () -> service.confirm(owner, conversation, message, edits));
        assertThat(thrown).isInstanceOf(ChatProblemException.class);
        verify(cards, never()).markStarted(any(), any(), any());
        verify(cards, never()).markImagesExpired(any());
        verify(cards, never()).amendOpen(any(), any());
        return (ChatProblemException) thrown;
    }

    private RunView scriptRun() {
        return new RunView(runId, workflow, owner, "running", null, null, NOW, null, List.of());
    }

    @Test
    void aScriptStartsFromTheStoredCardAtTheAgreedTotalAndAppendsOneRunMessage() {
        openScript();
        when(videos.start(owner, PLAN, 9, false, "chat-card:" + message)).thenReturn(scriptRun());
        when(cards.markStarted(message, runId, script("pending", ""))).thenReturn(1, 0);
        when(cards.append(eq(owner), eq(conversation), eq("run"), anyString())).thenReturn(Optional.of(
                new StoredMessage(UUID.randomUUID(), 4, "assistant", "run", null, "{}", "done", NOW)));

        assertThat(service.confirm(owner, conversation, message, agreed(2, 9L)).runId()).isEqualTo(runId);
        // The other press of a double press read the card before the first one marked it started.
        assertThat(service.confirm(owner, conversation, message, agreed(2, 9L)).runId()).isEqualTo(runId);

        verify(cards).append(any(), any(), any(), any());
    }

    @Test
    void aScriptThatStartedAnswersItsRunAndAppendsNothing() {
        storedCard(script("started", ",\"runId\":\"" + runId + "\""));

        assertThat(service.confirm(owner, conversation, message, NO_EDITS).runId()).isEqualTo(runId);
        verify(videos, never()).start(any(), any(), anyLong(), anyBoolean(), any());
        verify(cards, never()).append(any(), any(), any(), any());
    }

    @Test
    void aScriptWithoutRevisionOrAgreedTotalIsInvalidAndAStaleOrClosedOneChanged() {
        storedCard(script("pending", ""));
        assertThat(scriptRefusal(agreed(null, 9L)).fieldErrors()).containsOnlyKeys("revision");
        assertThat(scriptRefusal(agreed(2, null)).fieldErrors()).containsOnlyKeys("agreedCredits");
        assertThat(scriptRefusal(agreed(1, 9L)).code()).isEqualTo("chat-card-changed");
        storedCard(script("parked", ""));
        assertThat(scriptRefusal(agreed(2, 9L)).code()).isEqualTo("chat-card-changed");
        verify(videos, never()).start(any(), any(), anyLong(), anyBoolean(), any());
    }

    @Test
    void aScriptWhosePriceChangedAnswersTheCurrentQuoteAndOpensAgain() {
        openScript();
        when(videos.start(any(), any(), anyLong(), anyBoolean(), any())).thenThrow(new ConflictException(
                new LocalizedMessage("workflow.composedVideo.priceChanged"), "COMPOSED_VIDEO_PRICE_CHANGED"));
        when(videos.quote(owner, PLAN)).thenReturn(estimate(15));

        ChatProblemException problem = scriptRefusal(agreed(2, 9L));

        verify(cards).releaseScript(conversation, message);
        assertThat(problem.code()).isEqualTo("chat-card-estimate-changed");
        assertThat(problem.properties().get("estimate")).isEqualTo(Map.of("totalCredits", 15L, "steps",
                List.of(Map.of("order", 1, "type", "render_video", "credits", 15L))));
    }

    @Test
    void aScriptWithAnUnpricedStepIsRefusedWithoutATotal() {
        openScript();
        when(videos.start(any(), any(), anyLong(), anyBoolean(), any())).thenThrow(new ConflictException(
                new LocalizedMessage("workflow.composedVideo.priceChanged"), "COMPOSED_VIDEO_PRICE_CHANGED"));
        when(videos.quote(owner, PLAN)).thenReturn(new WorkflowEstimateView(9, List.of(
                new WorkflowEstimateView.Line(UUID.randomUUID(), 1, "still", null))));

        ChatProblemException problem = scriptRefusal(agreed(2, 9L));

        assertThat(problem.code()).isEqualTo("chat-card-invalid");
        assertThat(problem.fieldErrors()).containsOnlyKeys("card");
        assertThat(problem.properties()).doesNotContainKey("estimate");
    }

    @Test
    void aStartThatMayHaveHappenedKeepsTheCardHeldAndTheNextPressGetsItsRun() {
        openScript();
        when(videos.start(owner, PLAN, 9, false, "chat-card:" + message))
                .thenThrow(new DataAccessResourceFailureException("connection lost")).thenReturn(scriptRun());

        assertThatThrownBy(() -> service.confirm(owner, conversation, message, agreed(2, 9L)))
                .isInstanceOf(DataAccessResourceFailureException.class);
        verify(cards, never()).releaseScript(any(), any());

        storedCard(script("starting", ""));
        assertThat(service.confirm(owner, conversation, message, agreed(2, 9L)).runId()).isEqualTo(runId);
        verify(cards).markStarted(message, runId, script("starting", ""));
    }

    @Test
    void aPressThatLostToAFinishedStartAnswersItsRun() {
        when(cards.conversationOwned(owner, conversation)).thenReturn(true);
        when(cards.card(conversation, message)).thenReturn(
                Optional.of(new StoredMessage(message, 3, "assistant", "card", null, script("pending", ""), "done", NOW)),
                Optional.of(new StoredMessage(message, 3, "assistant", "card", null,
                        script("started", ",\"runId\":\"" + runId + "\""), "done", NOW)));

        assertThat(service.confirm(owner, conversation, message, agreed(2, 9L)).runId()).isEqualTo(runId);
        verify(videos, never()).start(any(), any(), anyLong(), anyBoolean(), any());
    }

    @Test
    void aScriptWithARefusedUploadStaysOpen() {
        openScript();
        LocalizedMessage notAnImage = new LocalizedMessage("upload.notAnImage");
        when(videos.start(any(), any(), anyLong(), anyBoolean(), any()))
                .thenThrow(new UploadRejectedException("uploadIds", new LocalizedMessage("upload.again")))
                .thenThrow(new UploadRejectedException("uploadIds", notAnImage));

        assertThat(scriptRefusal(agreed(2, 9L)).code()).isEqualTo("chat-card-images-expired");
        ChatProblemException refused = scriptRefusal(agreed(2, 9L));
        assertThat(refused.code()).isEqualTo("chat-card-invalid");
        assertThat(refused.fieldErrors()).containsOnlyKeys("attachments").containsEntry("attachments", notAnImage);
    }

    @Test
    void cardFieldsAndCardEstimateCoverRemainingBranches() {
        ConstraintViolation<?> vDistinct = mockViolation("distinctUploads");
        ConstraintViolation<?> vOptional = mockViolation("noBlankOptionalClaims");
        List<String> refused = CardFields.refused(
                new ConstraintViolationException(Set.of(vDistinct, vOptional)), "valid", null, "  ");
        assertThat(refused).containsExactly("promotion", "attachments");

        JsonNode badExpiry = JSON.readTree("{\"expiresAt\":\"not-a-timestamp\"}");
        assertThat(CardEstimate.expiresAt(badExpiry)).isEmpty();
    }

    @SuppressWarnings("unchecked")
    private static ConstraintViolation<?> mockViolation(String propertyPath) {
        ConstraintViolation<Object> violation = mock(ConstraintViolation.class);
        Path path = new Path() {
            @Override
            public Iterator<Node> iterator() {
                return Collections.emptyIterator();
            }

            @Override
            public String toString() {
                return propertyPath;
            }
        };
        when(violation.getPropertyPath()).thenReturn(path);
        return violation;
    }
}
