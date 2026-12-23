package com.flowcortex.app.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.flowcortex.chat.config.ChatMemoryProperties;
import com.flowcortex.chat.memory.MemoryDue;
import com.flowcortex.chat.memory.MemoryLearningJob;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.user.api.UserView;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * Learning passes and the member's memory routes. Rows are seeded directly and the passes are driven by
 * {@code markDue(id, now)} and {@code runDue(now)} with a time the test chooses; each case counts model calls by a
 * marker only its own messages hold, because the cluster runner is off and every chat IT shares one database.
 */
@ChatIt
class ChatMemoryIT extends ChatItSupport {

    private static final String MEMORY = "/api/v1/chat/memory";
    private static final String FOLDERS = "/api/v1/chat/folders";

    record FactView(UUID id, String label, String value, Instant updatedAt) {
    }

    record FactList(List<FactView> items, boolean enabled) {
    }

    @Autowired
    private ChatTestConfig.ScriptedSlots slots;

    @Autowired
    private ChatTestConfig.SwitchableMemorySwitch memorySwitch;

    @Autowired
    private MemoryDue due;

    @Autowired
    private MemoryLearningJob job;

    @Autowired
    private ChatMemoryProperties properties;

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    private long baseline;
    private long started;

    @BeforeEach
    void memorySetUp() {
        memorySwitch.enabled(true);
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
    }

    private Instant dueTime() {
        return now.plus(properties.debounce());
    }

    private int run(Instant at) {
        int claimed = job.runDue(at);
        started += claimed;
        return claimed;
    }

    private int runAndWait(Instant at) {
        int claimed = run(at);
        awaitPasses();
        return claimed;
    }

    private void awaitPasses() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (job.finished() - baseline < started) {
            assertThat(System.nanoTime()).as("passes finished: %d of %d", job.finished() - baseline, started)
                    .isLessThan(deadline);
            sleep(20);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static String marker() {
        return "mk" + UUID.randomUUID().toString().replace("-", "");
    }

    private static String ops(String... ops) {
        return "{\"ops\":[" + String.join(",", ops) + "]}";
    }

    private static String add(String key, String label, String value) {
        return "{\"op\":\"add\",\"factKey\":\"" + key + "\",\"label\":\"" + label + "\",\"value\":\"" + value + "\"}";
    }

    private static String update(String key, String value) {
        return "{\"op\":\"update\",\"factKey\":\"" + key + "\",\"label\":\"" + key + "\",\"value\":\"" + value + "\"}";
    }

    private static LlmJsonResult answer(String json) {
        return ChatTestConfig.ScriptedSlots.answered(json);
    }

    /** A conversation of {@code owner} with a user row 1 and an answer row 2, both carrying {@code marker}. */
    private UUID talk(UUID owner, String marker) {
        UUID id = conversation(owner, marker);
        seedMessage(id, 1, "user", "first-msg My shop is called Lan Coffee " + marker, "done");
        seedMessage(id, 2, "assistant", "first-reply Nice " + marker, "done");
        return id;
    }

    private void dueNow(UUID conversation) {
        due.markDue(conversation, now);
    }

    private int cursor(UUID conversation) {
        return jdbcTemplate.queryForObject("SELECT memory_through_seq FROM chat_conversation WHERE id = ?",
                Integer.class, conversation);
    }

    private int nextSeq(UUID conversation) {
        return jdbcTemplate.queryForObject("SELECT next_seq FROM chat_conversation WHERE id = ?", Integer.class,
                conversation);
    }

    private Instant dueAt(UUID conversation) {
        Timestamp at = jdbcTemplate.queryForObject("SELECT memory_due_at FROM chat_conversation WHERE id = ?",
                Timestamp.class, conversation);
        return at == null ? null : at.toInstant();
    }

    private void lease(UUID conversation, Instant until) {
        jdbcTemplate.update("UPDATE chat_conversation SET memory_lease_until = ? WHERE id = ?",
                Timestamp.from(until), conversation);
    }

    private boolean leased(UUID conversation) {
        return jdbcTemplate.queryForObject("SELECT memory_lease_until IS NOT NULL FROM chat_conversation "
                + "WHERE id = ?", Boolean.class, conversation);
    }

    private UUID fact(UUID owner, String key, String value, Instant updatedAt) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO chat_memory_fact (id, owner_id, fact_key, label, value, updated_at) "
                + "VALUES (?, ?, ?, ?, ?, ?)", id, owner, key, key, value, Timestamp.from(updatedAt));
        return id;
    }

    private void seedFacts(UUID owner, int count) {
        jdbcTemplate.update("INSERT INTO chat_memory_fact (id, owner_id, fact_key, label, value) "
                + "SELECT gen_random_uuid(), ?, 'k' || g, 'L' || g, 'v' || g FROM generate_series(1, ?) g",
                owner, count);
    }

    private int factCount(UUID owner) {
        return rows("chat_memory_fact", "owner_id", owner);
    }

    private List<String> values(UUID owner) {
        return jdbcTemplate.queryForList("SELECT value FROM chat_memory_fact WHERE owner_id = ? ORDER BY fact_key",
                String.class, owner);
    }

    private String valueOf(UUID owner, String key) {
        List<String> found = jdbcTemplate.queryForList("SELECT value FROM chat_memory_fact "
                + "WHERE owner_id = ? AND fact_key = ?", String.class, owner, key);
        return found.isEmpty() ? null : found.getFirst();
    }

    private ResponseEntity<Void> deleteRoute(String token, String path) {
        return restTemplate.exchange(MEMORY + path, HttpMethod.DELETE, new HttpEntity<>(bearer(token)), Void.class);
    }

    private ResponseEntity<FactList> list(String token) {
        return restTemplate.exchange(MEMORY, HttpMethod.GET, new HttpEntity<>(bearer(token)), FactList.class);
    }

    // ---- learning -------------------------------------------------------------------------------------------

    @Test
    void markingDueTwiceInTheWindowKeepsTheTimeOfTheFirst() {
        UUID conversation = conversation(UUID.randomUUID(), marker());

        due.markDue(conversation, now);
        due.markDue(conversation, now.plus(Duration.ofMinutes(1)));

        assertThat(dueAt(conversation)).isEqualTo(dueTime());
    }

    @Test
    void aConversationIsLearnedOnlyOnceDueAndItsFactsAndCursorLand() {
        UUID owner = UUID.randomUUID();
        String marker = marker();
        UUID conversation = talk(owner, marker);
        dueNow(conversation);
        slots.script(marker, answer(ops(add("brand_name", "Brand", "Lan Coffee"),
                add("preferred_format", "Format", "9:16 videos"))));

        int early = runAndWait(dueTime().minusSeconds(60));
        assertThat(early).isZero();
        assertThat(slots.requestsFor(marker)).isEmpty();

        runAndWait(dueTime());

        assertThat(slots.requestsFor(marker)).hasSize(1);
        assertThat(values(owner)).containsExactlyInAnyOrder("Lan Coffee", "9:16 videos");
        assertThat(cursor(conversation)).isEqualTo(2);
        assertThat(dueAt(conversation)).isNull();
        assertThat(leased(conversation)).isFalse();
    }

    @Test
    void messagesAnEditReplacedAreNeverSentToTheModelAndTheCursorPassesThem() {
        String marker = marker();
        UUID conversation = talk(UUID.randomUUID(), marker);
        jdbcTemplate.update("UPDATE chat_message SET superseded_at = now() WHERE conversation_id = ?", conversation);
        seedMessage(conversation, 3, "user", "edited-msg " + marker, "done");
        seedMessage(conversation, 4, "assistant", "edited-reply", "done");
        dueNow(conversation);
        slots.script(marker, answer(ops()));

        runAndWait(dueTime());

        assertThat(slots.requestsFor(marker)).singleElement().extracting(request -> request.userText()).asString()
                .contains("edited-msg", "edited-reply").doesNotContain("first-msg", "first-reply");
        assertThat(cursor(conversation)).isEqualTo(4);
    }

    @Test
    void rememberingOffMakesNoClaimAndNoModelCall() {
        String marker = marker();
        UUID conversation = talk(UUID.randomUUID(), marker);
        dueNow(conversation);
        memorySwitch.enabled(false);

        assertThat(run(dueTime())).isZero();

        assertThat(slots.requestsFor(marker)).isEmpty();
        assertThat(dueAt(conversation)).isEqualTo(dueTime());
    }

    @Test
    void theSecondPassSendsOnlyTheMessagesAddedSinceTheFirst() {
        UUID owner = UUID.randomUUID();
        String marker = marker();
        UUID conversation = talk(owner, marker);
        dueNow(conversation);
        slots.script(marker, answer(ops()), answer(ops()));
        runAndWait(dueTime());
        seedMessage(conversation, 3, "user", "second-msg I prefer square images " + marker, "done");
        seedMessage(conversation, 4, "assistant", "second-reply Noted " + marker, "done");
        due.markDue(conversation, dueTime());

        runAndWait(dueTime().plus(properties.debounce()));

        List<LlmSlotRequest> requests = slots.requestsFor(marker);
        assertThat(requests).hasSize(2);
        assertThat(requests.get(1).userText()).contains("second-msg").contains("second-reply")
                .doesNotContain("first-msg").doesNotContain("first-reply");
        assertThat(cursor(conversation)).isEqualTo(4);
    }

    @Test
    void sixtyMessagesSendFortyAndTheConversationIsDueAgainAtThatTime() {
        UUID owner = UUID.randomUUID();
        String marker = marker();
        UUID conversation = conversation(owner, marker);
        for (int seq = 1; seq <= 60; seq++) {
            seedMessage(conversation, seq, "user", "line" + seq + "x " + marker, "done");
        }
        dueNow(conversation);
        slots.script(marker, answer(ops()));
        Instant at = dueTime();

        runAndWait(at);

        String sent = slots.requestsFor(marker).getFirst().userText();
        assertThat(sent).contains("line40x").doesNotContain("line41x");
        assertThat(cursor(conversation)).isEqualTo(40);
        assertThat(dueAt(conversation)).isEqualTo(at);
    }

    @Test
    void onlyAFailedAnswerAndACardAfterTheCursorMakeNoCallAndMovePastThemWithoutBeingDue() {
        UUID owner = UUID.randomUUID();
        String marker = marker();
        UUID conversation = talk(owner, marker);
        jdbcTemplate.update("UPDATE chat_conversation SET memory_through_seq = 2 WHERE id = ?", conversation);
        seedMessage(conversation, 3, "assistant", "half an answer " + marker, "failed");
        jdbcTemplate.update("INSERT INTO chat_message (id, conversation_id, seq, role, kind, payload, status) "
                + "VALUES (?, ?, 4, 'assistant', 'card', '{}'::jsonb, 'done')", UUID.randomUUID(), conversation);
        jdbcTemplate.update("UPDATE chat_conversation SET next_seq = 5 WHERE id = ?", conversation);
        dueNow(conversation);

        runAndWait(dueTime());

        assertThat(slots.requestsFor(marker)).isEmpty();
        assertThat(cursor(conversation)).isEqualTo(4);
        assertThat(dueAt(conversation)).isNull();
    }

    @Test
    void aFailedCallAndAMalformedAnswerChangeNoFactAndKeepTheCursor() {
        UUID owner = UUID.randomUUID();
        fact(owner, "kept", "stays", now);
        String failing = marker();
        String malformed = marker();
        UUID failedConversation = talk(owner, failing);
        UUID malformedConversation = talk(owner, malformed);
        dueNow(failedConversation);
        dueNow(malformedConversation);
        slots.script(failing, new LlmJsonResult.Failed(LlmJsonResult.Kind.TIMEOUT));
        slots.script(malformed, answer("this is not json"));

        runAndWait(dueTime());

        assertThat(slots.requestsFor(failing)).hasSize(1);
        assertThat(slots.requestsFor(malformed)).hasSize(1);
        assertThat(values(owner)).containsExactly("stays");
        for (UUID conversation : List.of(failedConversation, malformedConversation)) {
            assertThat(cursor(conversation)).isZero();
            assertThat(dueAt(conversation)).isNull();
            assertThat(leased(conversation)).isFalse();
        }
    }

    @Test
    void aConversationDeletedDuringAHeldCallHasNothingApplied() throws InterruptedException {
        UUID owner = UUID.randomUUID();
        String marker = marker();
        UUID conversation = talk(owner, marker);
        dueNow(conversation);
        slots.script(marker, answer(ops(add("brand_name", "Brand", "Lan Coffee"))));
        ChatTestConfig.ScriptedSlots.Hold hold = slots.hold(marker);
        run(dueTime());
        assertThat(hold.entered.await(10, TimeUnit.SECONDS)).isTrue();

        jdbcTemplate.update("DELETE FROM chat_conversation WHERE id = ?", conversation);
        hold.release();
        awaitPasses();

        assertThat(factCount(owner)).isZero();
    }

    @Test
    void twoRunDueCallsInParallelMakeOneModelCallForTheConversation() throws Exception {
        String marker = marker();
        UUID conversation = talk(UUID.randomUUID(), marker);
        dueNow(conversation);
        slots.script(marker, answer(ops()));
        ChatTestConfig.ScriptedSlots.Hold hold = slots.hold(marker);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> claims = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                claims.add(pool.submit(() -> {
                    go.await();
                    return job.runDue(dueTime());
                }));
            }
            go.countDown();
            int claimed = 0;
            for (Future<Integer> claim : claims) {
                claimed += claim.get(30, TimeUnit.SECONDS);
            }
            started += claimed;
            assertThat(claimed).isEqualTo(1);
            assertThat(hold.entered.await(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            hold.release();
            pool.shutdownNow();
        }
        awaitPasses();

        assertThat(slots.requestsFor(marker)).hasSize(1);
    }

    @Test
    void anUnexpiredLeaseIsLeftAloneAndAnExpiredOneIsReclaimed() {
        UUID owner = UUID.randomUUID();
        String marker = marker();
        UUID conversation = talk(owner, marker);
        dueNow(conversation);
        slots.script(marker, answer(ops(add("brand_name", "Brand", "Lan Coffee"))));
        lease(conversation, dueTime().plusSeconds(60));

        assertThat(runAndWait(dueTime())).isZero();
        lease(conversation, dueTime().minusSeconds(1));
        assertThat(runAndWait(dueTime())).isEqualTo(1);

        assertThat(values(owner)).containsExactly("Lan Coffee");
    }

    @Test
    void moreDueRowsThanWorkersClaimOnlyTheFreeWorkersAndTheRestStayUnleased() throws InterruptedException {
        int workers = properties.workers();
        List<UUID> conversations = new ArrayList<>();
        List<ChatTestConfig.ScriptedSlots.Hold> holds = new ArrayList<>();
        for (int i = 0; i < workers + 2; i++) {
            String marker = marker();
            UUID conversation = talk(UUID.randomUUID(), marker);
            due.markDue(conversation, now.plusSeconds(i));
            conversations.add(conversation);
            holds.add(slots.hold(marker));
        }

        int claimed = run(dueTime().plusSeconds(60));
        for (int i = 0; i < claimed; i++) {
            assertThat(holds.get(i).entered.await(10, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(claimed).isEqualTo(workers);
        assertThat(conversations.stream().filter(this::leased).count()).isEqualTo(workers);
        assertThat(conversations.stream().filter(c -> dueAt(c) != null && !leased(c)).count()).isEqualTo(2);
        holds.forEach(ChatTestConfig.ScriptedSlots.Hold::release);
        awaitPasses();
    }

    @Test
    void atTheCapAnUpdateIsAppliedAndANewKeyIsDropped() {
        UUID owner = UUID.randomUUID();
        seedFacts(owner, properties.maxFacts());
        String marker = marker();
        UUID conversation = talk(owner, marker);
        dueNow(conversation);
        slots.script(marker, answer(ops(add("brand_new", "New", "dropped"), update("k1", "changed"))));

        runAndWait(dueTime());

        assertThat(factCount(owner)).isEqualTo(properties.maxFacts());
        assertThat(valueOf(owner, "k1")).isEqualTo("changed");
        assertThat(valueOf(owner, "brand_new")).isNull();
    }

    @Test
    void twoPassesOfOneMemberAtOneBelowTheCapEndAtTheCap() throws InterruptedException {
        UUID owner = UUID.randomUUID();
        seedFacts(owner, properties.maxFacts() - 1);
        String first = marker();
        String second = marker();
        UUID one = talk(owner, first);
        UUID two = talk(owner, second);
        dueNow(one);
        dueNow(two);
        slots.script(first, answer(ops(add("new_a", "A", "a"))));
        slots.script(second, answer(ops(add("new_b", "B", "b"))));
        ChatTestConfig.ScriptedSlots.Hold holdOne = slots.hold(first);
        ChatTestConfig.ScriptedSlots.Hold holdTwo = slots.hold(second);
        run(dueTime());
        assertThat(holdOne.entered.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(holdTwo.entered.await(10, TimeUnit.SECONDS)).isTrue();

        holdOne.release();
        holdTwo.release();
        awaitPasses();

        assertThat(factCount(owner)).isEqualTo(properties.maxFacts());
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM chat_memory_fact WHERE owner_id = ? "
                + "AND fact_key IN ('new_a', 'new_b')", Integer.class, owner)).isEqualTo(1);
    }

    @Test
    void anUpdateAfterADeleteOneDuringAHeldCallLeavesTheFactDeleted() throws InterruptedException {
        UserView lan = member("memory-race");
        String token = login(lan.email());
        UUID brand = fact(lan.id(), "brand_name", "Lan Coffee", now);
        String marker = marker();
        UUID conversation = talk(lan.id(), marker);
        dueNow(conversation);
        slots.script(marker, answer(ops(update("brand_name", "Other"))));
        ChatTestConfig.ScriptedSlots.Hold hold = slots.hold(marker);
        run(dueTime());
        assertThat(hold.entered.await(10, TimeUnit.SECONDS)).isTrue();

        ResponseEntity<Void> deleted = deleteRoute(token, "/" + brand);
        hold.release();
        awaitPasses();

        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(valueOf(lan.id(), "brand_name")).isNull();
    }

    @Test
    void deletingOneFactMovesTheCursorOfAnotherDueConversationOfTheMember() {
        UserView lan = member("memory-forget-one");
        String token = login(lan.email());
        UUID brand = fact(lan.id(), "brand_name", "Lan Coffee", now);
        fact(lan.id(), "tone", "friendly", now);
        UUID other = talk(lan.id(), marker());
        dueNow(other);

        ResponseEntity<Void> deleted = deleteRoute(token, "/" + brand);

        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(dueAt(other)).isNull();
        assertThat(cursor(other)).isEqualTo(nextSeq(other) - 1);
        assertThat(values(lan.id())).containsExactly("friendly");
    }

    @Test
    void deleteAllIssuedWhileAPassIsHeldCompletesCleanlyAndNothingIsStored() throws InterruptedException {
        UserView lan = member("memory-forget-all");
        String token = login(lan.email());
        fact(lan.id(), "tone", "friendly", now);
        String marker = marker();
        UUID conversation = talk(lan.id(), marker);
        dueNow(conversation);
        slots.script(marker, answer(ops(add("brand_name", "Brand", "Lan Coffee"))));
        ChatTestConfig.ScriptedSlots.Hold hold = slots.hold(marker);
        run(dueTime());
        assertThat(hold.entered.await(10, TimeUnit.SECONDS)).isTrue();

        ResponseEntity<Void> deleted = deleteRoute(token, "");
        hold.release();
        awaitPasses();

        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(factCount(lan.id())).isZero();
        assertThat(cursor(conversation)).isEqualTo(nextSeq(conversation) - 1);
        assertThat(dueAt(conversation)).isNull();
    }

    @Test
    void contactDetailsFromTheModelAreNotStored() {
        UUID owner = UUID.randomUUID();
        String marker = marker();
        UUID conversation = talk(owner, marker);
        dueNow(conversation);
        slots.script(marker, answer(ops(add("phone", "Phone", "0912 345 678"), add("email", "Email", "lan@example.com"),
                add("brand_name", "Brand", "Lan Coffee"))));

        runAndWait(dueTime());

        assertThat(values(owner)).containsExactly("Lan Coffee");
    }

    @Test
    void theLearningRequestNamesTheSlotAndCarriesNoIdentifier() {
        UserView lan = member("memory-request");
        String marker = marker();
        UUID conversation = talk(lan.id(), marker);
        UUID message = jdbcTemplate.queryForObject("SELECT id FROM chat_message WHERE conversation_id = ? AND seq = 1",
                UUID.class, conversation);
        dueNow(conversation);
        slots.script(marker, answer(ops()));

        runAndWait(dueTime());

        LlmSlotRequest request = slots.requestsFor(marker).getFirst();
        assertThat(request.slot()).isEqualTo("chat-memory");
        assertThat(request.temperature()).isZero();
        for (String id : List.of(lan.id().toString(), conversation.toString(), message.toString(),
                lan.email())) {
            assertThat(request.userText()).doesNotContain(id);
            assertThat(request.systemInstruction()).doesNotContain(id);
        }
    }

    // ---- routes ---------------------------------------------------------------------------------------------

    @Test
    void theListIsNewestFirstAndEnabledFollowsTheSwitch() {
        UserView lan = member("memory-list");
        String token = login(lan.email());
        fact(lan.id(), "older", "first", now.minusSeconds(60));
        fact(lan.id(), "newer", "second", now);

        memorySwitch.enabled(true);
        FactList on = list(token).getBody();
        memorySwitch.enabled(false);
        FactList off = list(token).getBody();

        assertThat(on.items()).extracting(FactView::value).containsExactly("second", "first");
        assertThat(on.items().getFirst().id()).isNotNull();
        assertThat(on.items().getFirst().label()).isEqualTo("newer");
        assertThat(on.items().getFirst().updatedAt()).isEqualTo(now);
        assertThat(on.enabled()).isTrue();
        assertThat(off.enabled()).isFalse();
        assertThat(off.items()).hasSize(2);
    }

    @Test
    void aMemberWithNoFactListsAnEmptyList() {
        ResponseEntity<FactList> response = list(login(member("memory-empty").email()));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().items()).isEmpty();
    }

    @Test
    void deletingOwnFactAnswers204AndTheFactIsGone() {
        UserView lan = member("memory-own");
        String token = login(lan.email());
        UUID gone = fact(lan.id(), "brand_name", "Lan Coffee", now);
        fact(lan.id(), "tone", "friendly", now);

        ResponseEntity<Void> deleted = deleteRoute(token, "/" + gone);

        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(list(token).getBody().items()).extracting(FactView::label).containsExactly("tone");
    }

    @Test
    void anotherMembersFactAnswersTheSame404AsAnIdThatNeverExistedAndMovesNothing() {
        UserView lan = member("memory-lan");
        UserView binh = member("memory-binh");
        UUID lansFact = fact(lan.id(), "brand_name", "Lan Coffee", now);
        UUID lansConversation = talk(lan.id(), marker());
        UUID binhsConversation = talk(binh.id(), marker());
        dueNow(lansConversation);
        String binhToken = login(binh.email());

        ResponseEntity<Problem> foreign = restTemplate.exchange(MEMORY + "/" + lansFact, HttpMethod.DELETE,
                new HttpEntity<>(bearer(binhToken)), Problem.class);
        ResponseEntity<Problem> unknown = restTemplate.exchange(MEMORY + "/" + UUID.randomUUID(), HttpMethod.DELETE,
                new HttpEntity<>(bearer(binhToken)), Problem.class);

        assertThat(foreign.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(foreign.getBody().type()).isEqualTo(PROBLEMS.resolve("chat-memory-fact-not-found"));
        assertThat(foreign.getBody()).isEqualTo(unknown.getBody());
        assertThat(valueOf(lan.id(), "brand_name")).isEqualTo("Lan Coffee");
        assertThat(cursor(lansConversation)).isZero();
        assertThat(dueAt(lansConversation)).isEqualTo(dueTime());
        assertThat(cursor(binhsConversation)).isZero();
    }

    @Test
    void deletingAllWithNoneAnswers204() {
        ResponseEntity<Void> deleted = deleteRoute(login(member("memory-none").email()), "");

        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    void withTheConsoleChatSwitchOffListingAndDeletingAllStillWork() {
        UserView lan = member("memory-console-off");
        String token = login(lan.email());
        fact(lan.id(), "brand_name", "Lan Coffee", now);
        jdbcTemplate.update("UPDATE chat_settings SET enabled = false WHERE id = 1");

        ResponseEntity<FactList> listed = list(token);
        ResponseEntity<Void> deleted = deleteRoute(token, "");

        assertThat(listed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listed.getBody().items()).hasSize(1);
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(factCount(lan.id())).isZero();
    }

    @Test
    void deletingAllWhileTheFolderOfTheMembersConversationsIsDeletedEndsCleanly() throws Exception {
        UserView lan = member("memory-folder-race");
        String token = login(lan.email());
        fact(lan.id(), "brand_name", "Lan Coffee", now);
        fact(lan.id(), "tone", "friendly", now);
        UUID folder = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO chat_folder (id, owner_id, name) VALUES (?, ?, 'Shop')", folder, lan.id());
        for (int i = 0; i < 5; i++) {
            UUID filed = talk(lan.id(), marker());
            jdbcTemplate.update("UPDATE chat_conversation SET folder_id = ? WHERE id = ?", folder, filed);
        }
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ResponseEntity<Void>> memory = pool.submit(() -> {
                go.await();
                return deleteRoute(token, "");
            });
            Future<ResponseEntity<Void>> folderDelete = pool.submit(() -> {
                go.await();
                return restTemplate.exchange(FOLDERS + "/" + folder, HttpMethod.DELETE,
                        new HttpEntity<>(bearer(token)), Void.class);
            });
            go.countDown();

            assertThat(memory.get(30, TimeUnit.SECONDS).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
            assertThatCode(() -> folderDelete.get(30, TimeUnit.SECONDS)).doesNotThrowAnyException();
        } catch (ExecutionException e) {
            throw new AssertionError("a delete failed with an exception", e);
        } finally {
            pool.shutdownNow();
        }

        assertThat(factCount(lan.id())).isZero();
    }
}
