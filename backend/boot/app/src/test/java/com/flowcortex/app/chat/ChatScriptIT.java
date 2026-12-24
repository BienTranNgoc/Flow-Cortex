package com.flowcortex.app.chat;

import static com.flowcortex.app.chat.ChatTestConfig.StubChatClient.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.app.media.ImageFixtures;
import com.flowcortex.chat.cards.CardStore;
import com.flowcortex.chat.cards.CardStore.Expected;
import com.flowcortex.chat.cards.CardStore.ScriptAppend;
import com.flowcortex.chat.cards.CardStore.ScriptOutcome;
import com.flowcortex.chat.cards.ScriptCard;
import com.flowcortex.llm.api.LlmChatOutcome;
import com.flowcortex.llm.api.LlmTool;
import com.flowcortex.llm.api.LlmTurn;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.ComposedVideoPlan;
import com.flowcortex.workflow.api.ComposedVideos;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Video script cards end to end with a scripted chat model and writer model: ask, card, edit, change in words,
 * set aside, price, run. Only the member's confirm starts a run. Composed videos are switched on for these cases only.
 */
@ChatIt
class ChatScriptIT extends ChatItSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final String DRAFT = "draft_video_script";

    @Autowired
    private ChatTestConfig.ScriptedSlots slots;

    @Autowired
    private ComposedVideos videos;

    @Autowired
    private CardStore cardStore;

    record SaveScene(String id, String narration, String source, UUID uploadId, String picture) {
    }

    record Save(Integer revision, String title, String audio, List<Att> photos, List<SaveScene> scenes) {
    }

    record Parked(Boolean parked) {
    }

    record Refusal(int status, String code, Map<String, String> errors) {
    }

    record PriceRequest(Integer revision) {
    }

    record PriceStep(int order, String type, Long credits) {
    }

    record Price(Integer revision, long totalCredits, List<PriceStep> steps) {
    }

    record Confirm(Integer revision, Long agreedCredits) {
    }

    record Confirmed(UUID runId) {
    }

    record Repriced(String code, Price estimate) {
    }

    record UploadRequest(String fileName, long size) {
    }

    record UploadGrant(UUID uploadId) {
    }

    @BeforeEach
    void composedVideosOn() {
        slots.reset();
        composedVideos(true);
    }

    @AfterEach
    void composedVideosOff() {
        slots.reset();
        composedVideos(false);
    }

    private void composedVideos(boolean on) {
        ReflectionTestUtils.setField(videos, "enabled", on);
    }

    private void modelDrafts(boolean revise) {
        stub.script(new LlmChatOutcome.Finished("stub", 4, 2, List.of(new LlmChatOutcome.ToolCall(DRAFT,
                "{\"request\":\"video quán cà phê\",\"revise\":" + revise + "}", null))));
    }

    private static String answer(String title, String... narrations) {
        List<Map<String, Object>> scenes = new ArrayList<>();
        for (String narration : narrations) {
            scenes.add(Map.of("narration", narration, "photo", 0, "picture", "Một quán cà phê"));
        }
        return JSON.writeValueAsString(Map.of("kind", "business", "topicMissing", false, "title", title, "audio",
                "VOICE_FEMALE", "audioStated", false, "requestedScenes", 3, "unsupported", List.of(), "scenes",
                scenes, "assumptions", List.of()));
    }

    private void writerAnswers(String marker, String json) {
        slots.script(marker, ChatTestConfig.ScriptedSlots.answered(json));
    }

    private UserView fundedMember(String prefix) {
        UserView member = member(prefix);
        await().atMost(WAIT).until(() -> jdbcTemplate.queryForObject(
                "SELECT count(*) FROM credit_wallet WHERE user_id = ?", Long.class, member.id()) == 1);
        jdbcTemplate.update("UPDATE credit_wallet SET balance = 1000 WHERE user_id = ?", member.id());
        return member;
    }

    private Sent sendAndAwait(String token, UUID conversation, String text, String status) {
        Sent sent = sendOk(token, conversation, text);
        await().atMost(WAIT).until(() -> status.equals(status(sent.assistantMessageId())));
        return sent;
    }

    private List<UUID> cards(UUID conversation) {
        return jdbcTemplate.queryForList("SELECT id FROM chat_message WHERE conversation_id = ? AND kind = 'card' "
                + "ORDER BY seq", UUID.class, conversation);
    }

    private JsonNode payload(UUID message) {
        return JSON.readTree(jdbcTemplate.queryForObject("SELECT payload::text FROM chat_message WHERE id = ?",
                String.class, message));
    }

    private String state(UUID card) {
        return payload(card).path("state").asString();
    }

    private <T> ResponseEntity<T> put(String token, UUID conversation, UUID card, String route, Object body,
            Class<T> type) {
        HttpHeaders headers = bearer(token);
        headers.set(HttpHeaders.ACCEPT_LANGUAGE, "vi");
        return restTemplate.exchange(BASE + "/" + conversation + "/cards/" + card + "/" + route, HttpMethod.PUT,
                new HttpEntity<>(body, headers), type);
    }

    /** The card's own scenes with the first narration replaced. */
    private Save edit(UUID card, String narration) {
        JsonNode payload = payload(card);
        List<SaveScene> scenes = new ArrayList<>();
        payload.path("scenes").forEach(scene -> scenes.add(new SaveScene(scene.path("id").asString(),
                scenes.isEmpty() ? narration : scene.path("narration").asString(), "ai", null,
                scene.path("picture").asString())));
        return new Save(payload.path("revision").intValue(), payload.path("title").asString(), "VOICE_FEMALE",
                List.of(), scenes);
    }

    private void assertNothingStartedOrSpent(UserView owner) {
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM workflow_run WHERE owner_id = ?", Integer.class,
                owner.id())).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM credit_wallet WHERE user_id = ?", Long.class,
                owner.id())).isEqualTo(1000);
    }

    @Test
    void askCardEditChangeInWordsAndSetAsideStartNothingAndSpendNothing() {
        UserView owner = fundedMember("script-flow");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        String marker = "quán-" + UUID.randomUUID();

        modelDrafts(false);
        // A number no member wrote, long enough never to appear inside the marker's UUID.
        writerAnswers(marker, answer("Quán", "Đã bán 987654321 ly", "Cảnh hai", "Cảnh ba"));
        Sent asked = sendAndAwait(token, conversation, "làm video " + marker + ", 3 cảnh", "done");

        assertThat(stub.requests.getFirst().tools()).extracting(LlmTool::name).contains(DRAFT);
        assertThat(cards(conversation)).hasSize(1);
        UUID first = cards(conversation).getFirst();
        assertThat(payload(first).path("scenes")).hasSize(3);
        assertThat(state(first)).isEqualTo("pending");
        assertThat(payload(first).path("assumptions").path(0).path("quote").asString()).isEqualTo("987654321");
        assertThat(payload(asked.assistantMessageId()).path("activity").asString()).isEqualTo("video_script");
        assertThat(events.updatesOf(first)).isEqualTo(1);

        assertThat(put(token, conversation, first, "script", edit(first, "Lời mình tự viết"), String.class)
                .getStatusCode().value()).isEqualTo(200);
        assertThat(payload(first).path("revision").intValue()).isEqualTo(1);

        modelDrafts(true);
        writerAnswers(marker, answer("Quán", "Lời mình tự viết", "Cảnh hai mới", "Cảnh ba"));
        sendAndAwait(token, conversation, "đổi cảnh 2", "done");

        assertThat(slots.requestsFor(marker).getLast().userText()).contains("Lời mình tự viết");
        assertThat(cards(conversation)).hasSize(2);
        UUID second = cards(conversation).getLast();
        assertThat(payload(second).path("version").intValue()).isEqualTo(2);
        assertThat(state(first)).isEqualTo("replaced");
        assertThat(state(second)).isEqualTo("pending");

        assertThat(put(token, conversation, second, "parked", new Parked(true), String.class).getStatusCode()
                .value()).isEqualTo(200);
        assertThat(put(token, conversation, second, "parked", new Parked(true), String.class).getStatusCode()
                .value()).isEqualTo(200);
        stub.script(ChatTestConfig.StubChatClient.finished(), text("Caption đây"));
        sendAndAwait(token, conversation, "viết caption cho quán", "done");
        assertThat(cards(conversation)).hasSize(2);
        assertThat(stub.requests.getLast().turns()).anySatisfy(turn -> assertThat(turn)
                .isInstanceOfSatisfying(LlmTurn.Model.class, model -> assertThat(model.text())
                        .contains("state set aside")));
        assertNothingStartedOrSpent(owner);
    }

    @Test
    void editingTheMessageThatAskedForAChangeOpensTheEditedCardAgain() {
        UserView owner = fundedMember("script-edit");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        String marker = "quán-" + UUID.randomUUID();
        modelDrafts(false);
        writerAnswers(marker, answer("Quán", "Một"));
        sendAndAwait(token, conversation, "làm video " + marker, "done");
        UUID first = cards(conversation).getFirst();
        put(token, conversation, first, "script", edit(first, "Lời mình tự viết"), String.class);
        modelDrafts(true);
        writerAnswers(marker, answer("Quán", "Bản hai"));
        Sent change = sendAndAwait(token, conversation, "đổi cảnh 1", "done");
        UUID second = cards(conversation).getLast();
        assertThat(state(first)).isEqualTo("replaced");

        ResponseEntity<Sent> edited = restTemplate.exchange(BASE + "/" + conversation + "/messages/"
                + change.userMessage().id() + "/edit", HttpMethod.POST, new HttpEntity<>(
                        new SendRequest("viết caption thôi", null), idempotent(token, UUID.randomUUID().toString())),
                Sent.class);
        await().atMost(WAIT).until(() -> "done".equals(status(edited.getBody().assistantMessageId())));

        assertThat(cardStore.openScript(conversation).orElseThrow().id()).isEqualTo(first);
        assertThat(cardStore.card(conversation, second)).isEmpty();
        assertThat(payload(first).path("scenes").path(0).path("narration").asString())
                .isEqualTo("Lời mình tự viết");
    }

    @Test
    void theRoutesAreTheOwnersOnlyRefuseStaleCardsAndAConfirmWithoutAnAgreedPrice() {
        UserView owner = fundedMember("script-owner");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        String marker = "quán-" + UUID.randomUUID();
        modelDrafts(false);
        writerAnswers(marker, answer("Quán", "Một"));
        sendAndAwait(token, conversation, "làm video " + marker, "done");
        UUID card = cards(conversation).getFirst();
        Save save = edit(card, "Khác");

        String stranger = login(member("script-stranger").email());
        ResponseEntity<Refusal> foreign = put(stranger, conversation, card, "script", save, Refusal.class);
        assertThat(foreign.getStatusCode().value()).isEqualTo(404);
        assertThat(put(stranger, conversation, card, "parked", new Parked(true), Refusal.class).getStatusCode()
                .value()).isEqualTo(404);
        assertThat(payload(card).path("revision").intValue()).isZero();
        assertThat(state(card)).isEqualTo("pending");

        assertThat(put(token, conversation, card, "script", save, String.class).getStatusCode().value())
                .isEqualTo(200);
        ResponseEntity<Refusal> stale = put(token, conversation, card, "script", save, Refusal.class);
        assertThat(stale.getStatusCode().value()).isEqualTo(409);
        assertThat(stale.getBody().code()).isEqualTo("chat-card-changed");

        ResponseEntity<Refusal> confirm = post(token, conversation, card, "confirm", null, Refusal.class);
        assertThat(confirm.getStatusCode().value()).isEqualTo(400);
        assertThat(confirm.getBody().code()).isEqualTo("chat-card-invalid");
        assertThat(confirm.getBody().errors()).containsOnlyKeys("revision", "agreedCredits");
        assertThat(post(stranger, conversation, card, "price", new PriceRequest(1), Refusal.class).getStatusCode()
                .value()).isEqualTo(404);
        assertThat(post(token, conversation, card, "price", new PriceRequest(0), Refusal.class).getBody().code())
                .isEqualTo("chat-card-changed");
        assertThat(state(card)).isEqualTo("pending");
        assertNothingStartedOrSpent(owner);
    }

    private <T> ResponseEntity<T> post(String token, UUID conversation, UUID card, String route, Object body,
            Class<T> type) {
        return restTemplate.exchange(BASE + "/" + conversation + "/cards/" + card + "/" + route, HttpMethod.POST,
                new HttpEntity<>(body, bearer(token)), type);
    }

    private UUID upload(UserView owner, String token) {
        byte[] bytes = ImageFixtures.png();
        UUID uploadId = restTemplate.exchange("/api/v1/uploads", HttpMethod.POST, new HttpEntity<>(
                new UploadRequest("a.png", bytes.length), bearer(token)), UploadGrant.class).getBody().uploadId();
        try (S3Client store = objectStore()) {
            store.putObject(request -> request.bucket(UPLOAD_BUCKET).key(owner.id() + "/" + uploadId)
                    .contentType("image/png"), RequestBody.fromBytes(bytes));
        }
        return uploadId;
    }

    /** A silent script of two scenes on one photo: its steps need no picture or voice provider. */
    private static Save silent(int revision, UUID photo) {
        return new Save(revision, "Quán", "NONE", List.of(new Att(photo, "a.png")),
                List.of(new SaveScene("s1", "Lời không đọc", "photo", photo, ""),
                        new SaveScene("s2", "", "photo", photo, "")));
    }

    @Test
    void theMemberPricesAndRunsAScriptOnceAndTheCardThenStaysAsItRan() {
        UserView owner = fundedMember("script-run");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        String marker = "quán-" + UUID.randomUUID();
        modelDrafts(false);
        writerAnswers(marker, answer("Quán", "Một"));
        sendAndAwait(token, conversation, "làm video " + marker, "done");
        UUID card = cards(conversation).getFirst();

        assertThat(put(token, conversation, card, "script", silent(0, UUID.randomUUID()), String.class)
                .getStatusCode().value()).isEqualTo(200);
        Price gone = post(token, conversation, card, "price", new PriceRequest(1), Price.class).getBody();
        ResponseEntity<Refusal> expired = post(token, conversation, card, "confirm",
                new Confirm(1, gone.totalCredits()), Refusal.class);
        assertThat(expired.getStatusCode().value()).isEqualTo(409);
        assertThat(expired.getBody().code()).isEqualTo("chat-card-images-expired");
        assertThat(state(card)).isEqualTo("pending");

        UUID photo = upload(owner, token);
        assertThat(put(token, conversation, card, "script", silent(1, photo), String.class).getStatusCode().value())
                .isEqualTo(200);
        Price price = post(token, conversation, card, "price", new PriceRequest(2), Price.class).getBody();
        WorkflowEstimateView quote = videos.quote(owner.id(), ComposedVideoPlan.of("Quán",
                ComposedVideoPlan.Audio.NONE, List.of(new ComposedVideoPlan.Scene("", photo, null),
                        new ComposedVideoPlan.Scene("", photo, null))));
        assertThat(price.revision()).isEqualTo(2);
        assertThat(price.totalCredits()).isEqualTo(quote.totalCredits()).isPositive();
        assertThat(price.steps()).extracting(PriceStep::credits).containsExactlyElementsOf(
                quote.steps().stream().map(WorkflowEstimateView.Line::credits).toList());

        ResponseEntity<Repriced> repriced = post(token, conversation, card, "confirm",
                new Confirm(2, price.totalCredits() + 1), Repriced.class);
        assertThat(repriced.getStatusCode().value()).isEqualTo(409);
        assertThat(repriced.getBody().code()).isEqualTo("chat-card-estimate-changed");
        assertThat(repriced.getBody().estimate().totalCredits()).isEqualTo(price.totalCredits());
        assertNothingStartedOrSpent(owner);

        Confirm agreed = new Confirm(2, price.totalCredits());
        CompletableFuture<ResponseEntity<Confirmed>> one = CompletableFuture.supplyAsync(
                () -> post(token, conversation, card, "confirm", agreed, Confirmed.class));
        CompletableFuture<ResponseEntity<Confirmed>> two = CompletableFuture.supplyAsync(
                () -> post(token, conversation, card, "confirm", agreed, Confirmed.class));
        assertThat(one.join().getStatusCode().value()).isEqualTo(200);
        assertThat(two.join().getStatusCode().value()).isEqualTo(200);
        UUID run = one.join().getBody().runId();
        assertThat(run).isNotNull().isEqualTo(two.join().getBody().runId());
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM workflow_run WHERE owner_id = ?", Integer.class,
                owner.id())).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM chat_message WHERE conversation_id = ? "
                + "AND kind = 'run'", Integer.class, conversation)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForList("SELECT type FROM run_step WHERE run_id = ? ORDER BY step_order",
                String.class, run)).isEqualTo(price.steps().stream().map(PriceStep::type).toList());
        assertThat(state(card)).isEqualTo("started");
        assertThat(payload(card).path("runId").asString()).isEqualTo(run.toString());

        assertThat(put(token, conversation, card, "script", silent(2, photo), String.class).getStatusCode().value())
                .isEqualTo(409);
        assertThat(put(token, conversation, card, "parked", new Parked(true), String.class).getStatusCode().value())
                .isEqualTo(409);
        modelDrafts(true);
        writerAnswers(marker, answer("Quán", "Bản khác"));
        sendAndAwait(token, conversation, "đổi cảnh 1", "done");
        assertThat(cards(conversation)).hasSize(2);
        assertThat(state(card)).isEqualTo("started");

        // As after a start whose run was never written on the card: no edit, and the next press gets that run.
        jdbcTemplate.update("UPDATE chat_message SET payload = (payload - 'runId') || '{\"state\":\"starting\"}'::jsonb "
                + "WHERE id = ?", card);
        assertThat(put(token, conversation, card, "script", silent(2, photo), String.class).getStatusCode().value())
                .isEqualTo(409);
        assertThat(post(token, conversation, card, "confirm", agreed, Confirmed.class).getBody().runId())
                .isEqualTo(run);
        assertThat(state(card)).isEqualTo("started");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM workflow_run WHERE owner_id = ?", Integer.class,
                owner.id())).isEqualTo(1);
    }

    @Test
    void photosAttachedEarlierAreOnTheCard() {
        UserView owner = fundedMember("script-photos");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        String marker = "quán-" + UUID.randomUUID();
        List<Att> photos = List.of(new Att(UUID.randomUUID(), "a.png"), new Att(UUID.randomUUID(), "b.png"));
        ResponseEntity<Sent> first = restTemplate.exchange(BASE + "/" + conversation + "/messages", HttpMethod.POST,
                new HttpEntity<>(new SendRequest("ảnh quán " + marker, photos),
                        idempotent(token, UUID.randomUUID().toString())), Sent.class);
        await().atMost(WAIT).until(() -> "done".equals(status(first.getBody().assistantMessageId())));

        modelDrafts(false);
        writerAnswers(marker, answer("Quán", "Một"));
        sendAndAwait(token, conversation, "làm video đi", "done");

        JsonNode card = payload(cards(conversation).getFirst());
        assertThat(card.path("photos")).extracting(photo -> photo.path("fileName").asString())
                .containsExactly("a.png", "b.png");
    }

    @Test
    void anUnknownTopicStoresNoCardAndTheModelAsks() {
        UserView owner = fundedMember("script-topic");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        String marker = "video-" + UUID.randomUUID();
        modelDrafts(false);
        stub.script(ChatTestConfig.StubChatClient.finished(), text("Video về gì vậy?"));
        writerAnswers(marker, "{\"topicMissing\":true}");

        Sent sent = sendAndAwait(token, conversation, "làm cho mình một " + marker, "done");

        assertThat(cards(conversation)).isEmpty();
        assertThat(row(sent.assistantMessageId()).get("body")).isEqualTo("Video về gì vậy?");
        assertThat(row(sent.assistantMessageId()).get("payload")).isNull();
    }

    @Test
    void aFailedDraftIsNotChargedAndTryingAgainUsesTheSameMessage() {
        UserView owner = fundedMember("script-failed");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        String marker = "quán-" + UUID.randomUUID();

        // Nothing scripted for the writer: the provider fails.
        modelDrafts(false);
        Sent sent = sendAndAwait(token, conversation, "làm video " + marker, "failed");

        assertThat(payload(sent.assistantMessageId()).path("error").asString()).isEqualTo("video_script");
        assertThat(cards(conversation)).isEmpty();
        await().atMost(WAIT).until(() -> memberCount(owner.id()) == 0);

        modelDrafts(false);
        writerAnswers(marker, answer("Quán", "Một"));
        ResponseEntity<Sent> retried = restTemplate.exchange(BASE + "/" + conversation + "/messages/"
                + sent.assistantMessageId() + "/retry", HttpMethod.POST,
                new HttpEntity<>(idempotent(token, UUID.randomUUID().toString())), Sent.class);
        await().atMost(WAIT).until(() -> "done".equals(status(retried.getBody().assistantMessageId())));
        assertThat(cards(conversation)).hasSize(1);
        assertThat(slots.requestsFor(marker).getLast().userText()).contains("làm video " + marker);
        assertNothingStartedOrSpent(owner);
    }

    @Test
    void stopWhileTheScriptIsWrittenEndsTheTurnAndNoCardAppears() throws Exception {
        UserView owner = fundedMember("script-stop");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        String marker = "quán-" + UUID.randomUUID();
        ChatTestConfig.ScriptedSlots.Hold hold = slots.hold(marker);
        modelDrafts(false);
        writerAnswers(marker, answer("Quán", "Một"));

        Sent sent = sendOk(token, conversation, "làm video " + marker);
        assertThat(hold.entered.await(WAIT.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS)).isTrue();
        assertThat(payload(sent.assistantMessageId()).path("activity").asString()).isEqualTo("video_script");
        restTemplate.exchange(BASE + "/" + conversation + "/messages/" + sent.assistantMessageId() + "/stop",
                HttpMethod.POST, new HttpEntity<>(bearer(token)), Void.class);

        await().atMost(Duration.ofSeconds(3)).until(() -> "stopped".equals(status(sent.assistantMessageId())));
        hold.release();
        await().atMost(WAIT).until(runner::idle);
        assertThat(cards(conversation)).isEmpty();
    }

    @Test
    void switchedOffTheToolIsNotOfferedAndACallOfItStoresNoCard() {
        composedVideos(false);
        UserView owner = fundedMember("script-off");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        modelDrafts(false);

        sendAndAwait(token, conversation, "làm video quán cà phê", "done");

        assertThat(stub.requests.getFirst().tools()).extracting(LlmTool::name).doesNotContain(DRAFT);
        assertThat(stub.requests.getFirst().systemInstruction()).doesNotContain(DRAFT);
        assertThat(stub.requests.getLast().turns()).contains(new LlmTurn.FunctionResult(DRAFT,
                "{\"error\":\"tool-not-allowed\",\"tool\":\"" + DRAFT + "\"}"));
        assertThat(cards(conversation)).isEmpty();
        assertThat(slots.requests).isEmpty();
    }

    @Test
    void theStoreKeepsOneOpenCardAndRefusesWhatItWasNotWrittenFrom() {
        UserView owner = member("script-store");
        UUID conversation = conversation(owner.id(), "Thread");
        UUID streaming = seedMessage(conversation, 1, "assistant", "", "streaming");

        CompletableFuture<ScriptAppend> one = CompletableFuture.supplyAsync(() -> append(owner, conversation,
                streaming, null));
        CompletableFuture<ScriptAppend> two = CompletableFuture.supplyAsync(() -> append(owner, conversation,
                streaming, null));
        assertThat(one.join().outcome()).isEqualTo(ScriptOutcome.STORED);
        assertThat(two.join().outcome()).isEqualTo(ScriptOutcome.STORED);
        List<UUID> stored = cards(conversation);
        assertThat(stored).extracting(this::state).containsExactly("replaced", "pending");
        UUID replaced = stored.getFirst();
        UUID open = stored.getLast();
        assertThat(cardStore.openScript(conversation).orElseThrow().id()).isEqualTo(open);

        assertThat(append(owner, conversation, streaming, new Expected(open, 7)).outcome())
                .isEqualTo(ScriptOutcome.CHANGED);
        assertThat(append(owner, conversation, streaming, new Expected(replaced, 0)).outcome())
                .isEqualTo(ScriptOutcome.CHANGED);
        assertThat(append(member("script-intruder"), conversation, streaming, null).outcome())
                .isEqualTo(ScriptOutcome.GONE);
        jdbcTemplate.update("UPDATE chat_message SET stop_requested = true WHERE id = ?", streaming);
        assertThat(append(owner, conversation, streaming, null).outcome()).isEqualTo(ScriptOutcome.ENDED);
        jdbcTemplate.update("UPDATE chat_message SET status = 'stopped', stop_requested = false WHERE id = ?",
                streaming);
        assertThat(append(owner, conversation, streaming, null).outcome()).isEqualTo(ScriptOutcome.ENDED);
        assertThat(cards(conversation)).containsExactlyElementsOf(stored);
        assertThat(state(open)).isEqualTo("pending");

        String token = login(owner.email());
        jdbcTemplate.update("UPDATE chat_message SET payload = payload || '{\"state\":\"parked\"}'::jsonb "
                + "WHERE id = ?", open);
        assertThat(put(token, conversation, replaced, "parked", new Parked(false), String.class).getStatusCode()
                .value()).isEqualTo(409);
        jdbcTemplate.update("UPDATE chat_message SET status = 'streaming' WHERE id = ?", streaming);
        UUID newer = append(owner, conversation, streaming, null).card().id();
        assertThat(state(open)).isEqualTo("parked");
        assertThat(put(token, conversation, open, "parked", new Parked(false), String.class).getStatusCode().value())
                .isEqualTo(200);
        assertThat(state(open)).isEqualTo("pending");
        assertThat(state(newer)).isEqualTo("replaced");
        jdbcTemplate.update("UPDATE chat_message SET status = 'stopped' WHERE id = ?", streaming);
    }

    private ScriptAppend append(UserView owner, UUID conversation, UUID answerId, Expected expected) {
        ScriptCard card = new ScriptCard(ScriptCard.TYPE, "pending", 1, 0, "Quán", true, "NONE", true, List.of(),
                List.of(new ScriptCard.Scene("s1", "", "ai", null, "a cafe")), List.of(), List.of());
        return cardStore.appendScript(owner.id(), conversation, answerId, JSON.writeValueAsString(card), expected);
    }
}
