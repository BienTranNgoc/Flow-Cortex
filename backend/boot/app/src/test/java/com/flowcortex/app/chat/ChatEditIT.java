package com.flowcortex.app.chat;

import static com.flowcortex.app.chat.ChatTestConfig.StubChatClient.finished;
import static com.flowcortex.app.chat.ChatTestConfig.StubChatClient.hold;
import static com.flowcortex.app.chat.ChatTestConfig.StubChatClient.signal;
import static com.flowcortex.app.chat.ChatTestConfig.StubChatClient.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.llm.api.LlmTurn;
import com.flowcortex.user.api.UserView;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Editing a sent message over HTTP: what it replaces, who reads the replaced rows, and every refusal. */
@ChatIt
class ChatEditIT extends ChatItSupport {

    private static final Duration WAIT = Duration.ofSeconds(8);

    record ListItem(UUID id, String preview) {
    }

    record ListBody(List<ListItem> items) {
    }

    @Test
    void anEditKeepsTheReplacedTurnsHiddenAndAnswersFromThereWithoutThem() {
        UserView owner = member("edit-happy");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        UUID kept = seedMessage(conversation, 1, "user", "kept question", "done");
        UUID keptAnswer = seedMessage(conversation, 2, "assistant", "kept answer", "done");
        UUID edited = seedMessage(conversation, 3, "user", "zebra old", "done");
        UUID oldAnswer = seedMessage(conversation, 4, "assistant", "zebra answer", "done");
        UUID later = seedMessage(conversation, 5, "user", "zebra later", "done");

        ResponseEntity<Sent> response = edit(token, conversation, edited, UUID.randomUUID().toString(), "  new words ",
                Sent.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        Sent sent = response.getBody();
        awaitDone(sent.assistantMessageId());
        assertThat(sent.userMessage().body()).isEqualTo("new words");
        assertThat(thread(token, conversation)).extracting(Msg::id)
                .containsExactly(kept, keptAnswer, sent.userMessage().id(), sent.assistantMessageId());
        for (UUID replaced : List.of(edited, oldAnswer, later)) {
            assertThat(row(replaced).get("superseded_at")).isNotNull();
        }
        assertThat(row(keptAnswer).get("superseded_at")).isNull();
        assertThat(stub.requests.getFirst().turns()).containsExactly(
                new LlmTurn.User("<<<MESSAGE>>>\nkept question\n<<<END>>>"), new LlmTurn.Model("kept answer"),
                new LlmTurn.User("<<<MESSAGE>>>\nnew words\n<<<END>>>"));
        assertThat(memberCount(owner.id())).isEqualTo(1);
        assertThat(search(token, "zebra")).isEmpty();
        assertThat(search(token, "words")).hasSize(1);
    }

    @Test
    void thePreviewSkipsReplacedMessages() {
        UserView owner = member("edit-preview");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        seedMessage(conversation, 1, "user", "live words", "done");
        UUID replaced = seedMessage(conversation, 2, "assistant", "replaced words", "done");
        jdbcTemplate.update("UPDATE chat_message SET superseded_at = now() WHERE id = ?", replaced);

        assertThat(search(token, "live")).singleElement().extracting(ListItem::preview).isEqualTo("live words");
    }

    @Test
    void anEditWhileAnAnswerStreamsIsRefusedAndChangesNothing() throws Exception {
        UserView owner = member("edit-busy");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        CountDownLatch emitted = new CountDownLatch(1);
        CountDownLatch gate = new CountDownLatch(1);
        stub.script(finished(), text("working"), signal(emitted), hold(gate));
        Sent first = sendOk(token, conversation, "one");
        assertThat(emitted.await(5, TimeUnit.SECONDS)).isTrue();

        ResponseEntity<Problem> refused = edit(token, conversation, first.userMessage().id(),
                UUID.randomUUID().toString(), "two", Problem.class);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(refused.getBody().type()).isEqualTo(PROBLEMS.resolve("chat-turn-in-progress"));
        assertThat(rows("chat_message", "conversation_id", conversation)).isEqualTo(2);
        assertThat(row(first.userMessage().id()).get("superseded_at")).isNull();
        assertThat(memberCount(owner.id())).isEqualTo(1);
        gate.countDown();
        awaitDone(first.assistantMessageId());
    }

    @Test
    void aRefusedChargeLeavesTheThreadAsItWas() {
        UserView owner = member("edit-quota");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        UUID question = seedMessage(conversation, 1, "user", "q", "done");
        seedMessage(conversation, 2, "assistant", "a", "done");
        setUsage("member:" + owner.id(), today(), 1_000_000);

        ResponseEntity<Problem> refused = edit(token, conversation, question, UUID.randomUUID().toString(), "x",
                Problem.class);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(thread(token, conversation)).extracting(Msg::body).containsExactly("q", "a");
    }

    @Test
    void anotherMemberAnAnswerAReplacedMessageAndAnEmptyTextAreRefused() {
        UserView owner = member("edit-refused");
        String token = login(owner.email());
        String stranger = login(member("edit-stranger").email());
        UUID conversation = conversation(owner.id(), "Thread");
        UUID question = seedMessage(conversation, 1, "user", "q", "done");
        UUID answer = seedMessage(conversation, 2, "assistant", "a", "done");
        String key = UUID.randomUUID().toString();

        assertThat(edit(stranger, conversation, question, key, "mine", Problem.class).getBody().type())
                .isEqualTo(PROBLEMS.resolve("chat-conversation-not-found"));
        assertThat(edit(token, conversation, UUID.randomUUID(), key, "x", Problem.class).getBody().type())
                .isEqualTo(PROBLEMS.resolve("chat-message-not-found"));
        assertThat(edit(token, conversation, answer, key, "x", Problem.class).getBody().type())
                .isEqualTo(PROBLEMS.resolve("chat-message-not-editable"));
        assertThat(edit(token, conversation, question, key, "  ", Problem.class).getBody().errors())
                .containsKey("text");
        assertThat(edit(token, conversation, question, null, "x", Problem.class).getBody().errors())
                .containsKey("Idempotency-Key");
        assertThat(thread(token, conversation)).extracting(Msg::id).containsExactly(question, answer);

        awaitDone(edit(token, conversation, question, key, "x", Sent.class).getBody().assistantMessageId());
        ResponseEntity<Problem> again = edit(token, conversation, question, UUID.randomUUID().toString(), "y",
                Problem.class);
        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(again.getBody().type()).isEqualTo(PROBLEMS.resolve("chat-message-not-editable"));
    }

    @Test
    void twoEditsRacingOnOneMessageLeaveOneLiveTurn() throws Exception {
        UserView owner = member("edit-race");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        UUID question = seedMessage(conversation, 1, "user", "q", "done");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> calls = List.of("a", "b").stream().map(words -> pool.submit(() -> {
                start.await();
                return edit(token, conversation, question, UUID.randomUUID().toString(), words, String.class)
                        .getStatusCode().value();
            })).toList();
            start.countDown();

            assertThat(List.of(calls.get(0).get(15, TimeUnit.SECONDS), calls.get(1).get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(202, 409);
            await().atMost(WAIT).until(runner::idle);
            assertThat(thread(token, conversation)).hasSize(2);
            assertThat(memberCount(owner.id())).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aRepeatedKeyReplaysTheEditOnce() {
        UserView owner = member("edit-replay");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        UUID question = seedMessage(conversation, 1, "user", "q", "done");
        String key = UUID.randomUUID().toString();

        Sent first = edit(token, conversation, question, key, "x", Sent.class).getBody();
        awaitDone(first.assistantMessageId());
        Sent second = edit(token, conversation, question, key, "x", Sent.class).getBody();

        assertThat(second.assistantMessageId()).isEqualTo(first.assistantMessageId());
        assertThat(second.userMessage().id()).isEqualTo(first.userMessage().id());
        assertThat(memberCount(owner.id())).isEqualTo(1);
    }

    private String title(UUID conversation) {
        return jdbcTemplate.queryForObject("SELECT title FROM chat_conversation WHERE id = ?", String.class,
                conversation);
    }

    @Test
    void editingTheFirstMessageRenamesAnAutomaticTitleSoItsOldWordsAreNotFound() {
        UserView owner = member("edit-title");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "quokka plans");
        UUID question = seedMessage(conversation, 1, "user", "quokka\nplans", "done");
        UUID later = seedMessage(conversation, 2, "user", "quokka plans", "done");

        awaitDone(edit(token, conversation, later, UUID.randomUUID().toString(), "newer", Sent.class).getBody()
                .assistantMessageId());
        assertThat(title(conversation)).isEqualTo("quokka plans");

        Sent first = edit(token, conversation, question, UUID.randomUUID().toString(), "wombat plans", Sent.class)
                .getBody();
        awaitDone(first.assistantMessageId());
        assertThat(title(conversation)).isEqualTo("wombat plans");
        assertThat(search(token, "quokka")).isEmpty();

        awaitDone(edit(token, conversation, first.userMessage().id(), UUID.randomUUID().toString(), "numbat",
                Sent.class).getBody().assistantMessageId());
        assertThat(title(conversation)).isEqualTo("numbat");
    }

    @Test
    void editingTheFirstMessageKeepsATitleTheMemberChose() {
        UserView owner = member("edit-own-title");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "My launch");
        UUID question = seedMessage(conversation, 1, "user", "quokka plans", "done");

        awaitDone(edit(token, conversation, question, UUID.randomUUID().toString(), "wombat", Sent.class).getBody()
                .assistantMessageId());

        assertThat(title(conversation)).isEqualTo("My launch");
    }

    private <T> ResponseEntity<T> edit(String token, UUID conversation, UUID message, String key, String words,
            Class<T> type) {
        return restTemplate.exchange(BASE + "/" + conversation + "/messages/" + message + "/edit", HttpMethod.POST,
                new HttpEntity<>(new SendRequest(words, null), idempotent(token, key)), type);
    }

    private List<Msg> thread(String token, UUID conversation) {
        return Arrays.asList(restTemplate.exchange(BASE + "/" + conversation + "/messages", HttpMethod.GET,
                new HttpEntity<>(bearer(token)), Msg[].class).getBody());
    }

    private List<ListItem> search(String token, String word) {
        return restTemplate.exchange(BASE + "?q=" + word, HttpMethod.GET, new HttpEntity<>(bearer(token)),
                ListBody.class).getBody().items();
    }

    private void awaitDone(UUID messageId) {
        await().atMost(WAIT).untilAsserted(() -> assertThat(status(messageId)).isEqualTo("done"));
        await().atMost(WAIT).until(runner::idle);
    }
}
