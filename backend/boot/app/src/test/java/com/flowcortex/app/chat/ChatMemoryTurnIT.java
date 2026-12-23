package com.flowcortex.app.chat;

import static com.flowcortex.app.chat.ChatTestConfig.StubChatClient.failed;
import static com.flowcortex.app.chat.ChatTestConfig.StubChatClient.finished;
import static com.flowcortex.app.chat.ChatTestConfig.StubChatClient.hold;
import static com.flowcortex.app.chat.ChatTestConfig.StubChatClient.signal;
import static com.flowcortex.app.chat.ChatTestConfig.StubChatClient.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.chat.config.ChatMemoryProperties;
import com.flowcortex.chat.memory.MemoryLearningJob;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.user.api.UserView;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;

/**
 * The learning schedule driven by real turns: a turn that ends marks its conversation due, moves its cursor past
 * it while remembering is off, or does nothing when it failed. Passes are driven by {@code runDue(now)} with a time
 * the test chooses; the cluster runner is off in tests.
 */
@ChatIt
class ChatMemoryTurnIT extends ChatItSupport {

    private static final Duration WAIT = Duration.ofSeconds(10);

    @Autowired
    private ChatTestConfig.ScriptedSlots slots;

    @Autowired
    private ChatTestConfig.SwitchableMemorySwitch memorySwitch;

    @Autowired
    private MemoryLearningJob job;

    @Autowired
    private ChatMemoryProperties properties;

    private long baseline;
    private long started;

    @BeforeEach
    void memorySetUp() {
        memorySwitch.enabled(false);
        slots.reset();
        jdbcTemplate.update("UPDATE chat_conversation SET memory_due_at = NULL, memory_lease_until = NULL "
                + "WHERE memory_due_at IS NOT NULL OR memory_lease_until IS NOT NULL");
        baseline = job.finished();
    }

    @AfterEach
    void memoryTearDown() {
        slots.reset();
        awaitPasses();
        memorySwitch.enabled(false);
        jdbcTemplate.update("UPDATE chat_conversation SET memory_due_at = NULL, memory_lease_until = NULL "
                + "WHERE memory_due_at IS NOT NULL OR memory_lease_until IS NOT NULL");
    }

    private void awaitPasses() {
        await().atMost(Duration.ofSeconds(30)).until(() -> job.finished() - baseline >= started);
    }

    private void awaitEnded(Sent sent) {
        await().atMost(WAIT).until(() -> !"streaming".equals(status(sent.assistantMessageId())));
        await().atMost(WAIT).until(runner::idle);
    }

    private static String marker() {
        return "mk" + UUID.randomUUID().toString().replace("-", "");
    }

    private Instant dueAt(UUID conversation) {
        Timestamp at = jdbcTemplate.queryForObject("SELECT memory_due_at FROM chat_conversation WHERE id = ?",
                Timestamp.class, conversation);
        return at == null ? null : at.toInstant();
    }

    private int cursor(UUID conversation) {
        return jdbcTemplate.queryForObject("SELECT memory_through_seq FROM chat_conversation WHERE id = ?",
                Integer.class, conversation);
    }

    private int nextSeq(UUID conversation) {
        return jdbcTemplate.queryForObject("SELECT next_seq FROM chat_conversation WHERE id = ?", Integer.class,
                conversation);
    }

    @Test
    void aTurnEndingDoneWhileRememberingIsOnMarksTheConversationDueADebounceAfterItsEnd() {
        memorySwitch.enabled(true);
        UserView owner = member("memturn-done");
        UUID conversation = conversation(owner.id(), "Thread");
        Instant before = Instant.now();

        Sent sent = sendOk(login(owner.email()), conversation, "hello " + marker());
        awaitEnded(sent);
        Instant after = Instant.now();

        assertThat(status(sent.assistantMessageId())).isEqualTo("done");
        assertThat(dueAt(conversation)).isBetween(before.plus(properties.debounce()).minusMillis(1),
                after.plus(properties.debounce()).plusMillis(1));
    }

    @Test
    void aStoppedTurnIsDueToo() throws Exception {
        memorySwitch.enabled(true);
        UserView owner = member("memturn-stopped");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        CountDownLatch emitted = new CountDownLatch(1);
        stub.script(finished(), text("partial"), signal(emitted), hold(new CountDownLatch(1)));
        Sent sent = sendOk(token, conversation, "go " + marker());
        assertThat(emitted.await(5, TimeUnit.SECONDS)).isTrue();

        restTemplate.exchange(BASE + "/" + conversation + "/messages/" + sent.assistantMessageId() + "/stop",
                HttpMethod.POST, new HttpEntity<>(bearer(token)), Void.class);
        awaitEnded(sent);

        assertThat(status(sent.assistantMessageId())).isEqualTo("stopped");
        assertThat(dueAt(conversation)).isNotNull();
    }

    @Test
    void aFailedTurnDoesNotScheduleAPass() {
        memorySwitch.enabled(true);
        UserView owner = member("memturn-failed");
        UUID conversation = conversation(owner.id(), "Thread");
        // The gateway asks a model that failed before any text once more.
        stub.script(failed());
        stub.script(failed());

        Sent sent = sendOk(login(owner.email()), conversation, "hello " + marker());
        awaitEnded(sent);

        assertThat(status(sent.assistantMessageId())).isEqualTo("failed");
        assertThat(dueAt(conversation)).isNull();
    }

    @Test
    void aTurnEndingDoneWhileRememberingIsOffIsNotDueAndTheCursorMovesPastIt() {
        UserView owner = member("memturn-off");
        UUID conversation = conversation(owner.id(), "Thread");

        Sent sent = sendOk(login(owner.email()), conversation, "hello " + marker());
        awaitEnded(sent);

        assertThat(status(sent.assistantMessageId())).isEqualTo("done");
        assertThat(dueAt(conversation)).isNull();
        assertThat(cursor(conversation)).isEqualTo(nextSeq(conversation) - 1).isEqualTo(2);
    }

    @Test
    void messagesSentWhileOffAreNotLearnedWhenItIsSwitchedOnAgain() {
        UserView owner = member("memturn-flip");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        String marker = marker();
        Sent whileOff = sendOk(token, conversation, "off-msg " + marker);
        awaitEnded(whileOff);

        memorySwitch.enabled(true);
        Sent whileOn = sendOk(token, conversation, "on-msg " + marker);
        awaitEnded(whileOn);
        slots.script(marker, ChatTestConfig.ScriptedSlots.answered("{\"ops\":[]}"));
        int claimed = job.runDue(Instant.now().plus(properties.debounce()).plusSeconds(60));
        started += claimed;
        awaitPasses();

        List<LlmSlotRequest> requests = slots.requestsFor(marker);
        assertThat(requests).hasSize(1);
        assertThat(requests.getFirst().userText()).contains("on-msg").doesNotContain("off-msg");
        assertThat(cursor(conversation)).isEqualTo(4);
    }
}
