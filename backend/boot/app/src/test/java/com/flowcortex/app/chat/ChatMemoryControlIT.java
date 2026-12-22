package com.flowcortex.app.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.chat.config.ChatMemoryProperties;
import com.flowcortex.chat.memory.MemoryDue;
import com.flowcortex.chat.memory.MemoryLearningJob;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.user.api.UserView;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * What a member can do with their memory: rewrite a fact, bring an earlier version back, take everything out as a
 * file, and switch remembering off for themselves. Learning passes are driven as in {@link ChatMemoryIT}.
 */
@ChatIt
class ChatMemoryControlIT extends ChatItSupport {

    private static final String MEMORY = "/api/v1/chat/memory";
    private static final Duration WAIT = Duration.ofSeconds(10);

    record Edit(String topic, String label, String value) {
    }

    record FactView(UUID id, String topic, String label, String value, String source, Instant updatedAt) {
    }

    record FactList(List<FactView> items, boolean enabled, boolean memberEnabled) {
    }

    record Version(int version, String topic, String label, String value, String source, Instant writtenAt,
            Instant replacedAt) {
    }

    record ExportedFact(String topic, String label, String value, String source, List<Version> earlierVersions) {
    }

    record Export(Instant exportedAt, List<ExportedFact> facts) {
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

    @BeforeEach
    void memoryOn() {
        memorySwitch.enabled(true);
        slots.reset();
        jdbcTemplate.update("UPDATE chat_conversation SET memory_due_at = NULL, memory_lease_until = NULL "
                + "WHERE memory_due_at IS NOT NULL OR memory_lease_until IS NOT NULL");
    }

    @AfterEach
    void memoryOff() {
        slots.reset();
        memorySwitch.enabled(false);
    }

    // ---- editing and versions -------------------------------------------------------------------------------

    @Test
    void aFactIsRewrittenRestoredAndItsVersionsGoWithIt() {
        UserView lan = member("control-edit");
        String token = login(lan.email());
        UUID id = fact(lan.id(), "tone", "Tone", "friendly");

        FactView edited = edit(token, id, new Edit("style", "Tone", " calm\nand short "), FactView.class).getBody();
        edit(token, id, new Edit("style", "Tone", "calm and short"), FactView.class);

        assertThat(edited).extracting(FactView::topic, FactView::label, FactView::value, FactView::source)
                .containsExactly("style", "Tone", "calm and short", "member");
        assertThat(versions(token, id)).singleElement().satisfies(version -> {
            assertThat(version.version()).isEqualTo(1);
            assertThat(version.topic()).isEqualTo("other");
            assertThat(version.value()).isEqualTo("friendly");
            assertThat(version.source()).isEqualTo("learned");
            assertThat(version.replacedAt()).isAfterOrEqualTo(version.writtenAt());
        });

        FactView restored = restore(token, id, 1, FactView.class).getBody();

        assertThat(restored).extracting(FactView::topic, FactView::value, FactView::source)
                .containsExactly("other", "friendly", "member");
        assertThat(versions(token, id)).extracting(Version::version, Version::value)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(2, "calm and short"),
                        org.assertj.core.groups.Tuple.tuple(1, "friendly"));

        restTemplate.exchange(MEMORY + "/" + id, HttpMethod.DELETE, new HttpEntity<>(bearer(token)), Void.class);
        assertThat(rows("chat_memory_fact_version", "fact_id", id)).isZero();
    }

    @Test
    void onlyTheLatestTwentyVersionsAreKept() {
        UserView lan = member("control-many");
        String token = login(lan.email());
        UUID id = fact(lan.id(), "tone", "Tone", "v0");

        for (int i = 1; i <= 22; i++) {
            edit(token, id, new Edit("style", "Tone", "v" + i), FactView.class);
        }

        assertThat(versions(token, id)).hasSize(20).extracting(Version::version).startsWith(22).endsWith(3);
    }

    @Test
    void anotherMemberAndAGuestReachNothingAndABadEditIsRefused() {
        UserView lan = member("control-lan");
        String lanToken = login(lan.email());
        String binhToken = login(member("control-binh").email());
        UUID id = fact(lan.id(), "tone", "Tone", "friendly");
        edit(lanToken, id, new Edit("style", "Tone", "calm"), FactView.class);
        Edit valid = new Edit("style", "Tone", "mine");

        assertThat(edit(binhToken, id, valid, Problem.class).getBody().type())
                .isEqualTo(PROBLEMS.resolve("chat-memory-fact-not-found"));
        assertThat(restTemplate.exchange(MEMORY + "/" + id + "/versions", HttpMethod.GET,
                new HttpEntity<>(bearer(binhToken)), Problem.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(restore(binhToken, id, 1, Problem.class).getBody().type())
                .isEqualTo(PROBLEMS.resolve("chat-memory-version-not-found"));
        assertThat(restore(lanToken, id, 9, Problem.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(export(binhToken).getBody().facts()).isEmpty();
        assertThat(restTemplate.getForEntity(MEMORY + "/export", String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(restTemplate.exchange(MEMORY + "/settings", HttpMethod.PUT,
                new HttpEntity<>(Map.of("enabled", false)), String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        assertThat(edit(lanToken, id, new Edit("nope", "", "lan@example.com"), Problem.class).getBody().errors())
                .containsOnlyKeys("topic", "label", "value");
        assertThat(list(lanToken).items()).extracting(FactView::value).containsExactly("calm");
    }

    @Test
    void theExportHoldsEveryFactWithItsVersionsAsANamedFile() {
        UserView lan = member("control-export");
        String token = login(lan.email());
        UUID id = fact(lan.id(), "tone", "Giọng", "thân thiện");
        fact(lan.id(), "brand", "Brand", "Lan Coffee");
        edit(token, id, new Edit("style", "Giọng", "điềm đạm"), FactView.class);

        ResponseEntity<Export> file = export(token);

        assertThat(file.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
                .matches("attachment; filename=\"nodi-memory-\\d{4}-\\d{2}-\\d{2}\\.json\"");
        assertThat(file.getBody().exportedAt()).isNotNull();
        assertThat(file.getBody().facts()).extracting(ExportedFact::value).containsExactly("điềm đạm", "Lan Coffee");
        assertThat(file.getBody().facts().getFirst().earlierVersions()).extracting(Version::value)
                .containsExactly("thân thiện");
    }

    // ---- learning -------------------------------------------------------------------------------------------

    @Test
    void aPassFilesNewFactsUnderATopicAndKeepsWhatItReplaces() {
        UserView lan = member("control-learn");
        String token = login(lan.email());
        UUID tone = fact(lan.id(), "tone", "Tone", "friendly");
        String marker = marker();
        UUID conversation = talk(lan.id(), marker);
        slots.script(marker, ChatTestConfig.ScriptedSlots.answered("{\"ops\":["
                + "{\"op\":\"add\",\"factKey\":\"shop\",\"label\":\"Shop\",\"value\":\"Lan Coffee\",\"topic\":\"brand\"},"
                + "{\"op\":\"update\",\"factKey\":\"tone\",\"label\":\"Tone\",\"value\":\"calm\",\"topic\":\"style\"}]}"));

        learn(conversation);

        assertThat(list(token).items()).extracting(FactView::label, FactView::topic, FactView::source)
                .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple("Shop", "brand", "learned"),
                        org.assertj.core.groups.Tuple.tuple("Tone", "style", "learned"));
        assertThat(versions(token, tone)).extracting(Version::value).containsExactly("friendly");
    }

    @Test
    void anEditMadeWhileAPassRunsIsNotOverwrittenByIt() throws InterruptedException {
        UserView lan = member("control-edit-race");
        String token = login(lan.email());
        UUID tone = fact(lan.id(), "tone", "Tone", "friendly");
        String marker = marker();
        UUID conversation = talk(lan.id(), marker);
        slots.script(marker, ChatTestConfig.ScriptedSlots.answered(
                "{\"ops\":[{\"op\":\"update\",\"factKey\":\"tone\",\"label\":\"Tone\",\"value\":\"stale\"}]}"));
        ChatTestConfig.ScriptedSlots.Hold hold = slots.hold(marker);
        long finished = job.finished();
        assertThat(claim(conversation)).isEqualTo(1);
        assertThat(hold.entered.await(10, TimeUnit.SECONDS)).isTrue();

        edit(token, tone, new Edit("style", "Tone", "mine"), FactView.class);
        hold.release();
        await().atMost(WAIT).until(() -> job.finished() > finished);

        assertThat(list(token).items()).extracting(FactView::value).containsExactly("mine");
    }

    @Test
    void messagesOlderThanAnEditNeverUndoItAndNewerOnesStillMay() {
        UserView lan = member("control-edit-order");
        String token = login(lan.email());
        UUID tone = fact(lan.id(), "tone", "Tone", "friendly");
        String before = marker();
        String elsewhere = marker();
        String after = marker();
        UUID conversation = talk(lan.id(), before);
        UUID other = talk(lan.id(), elsewhere);
        edit(token, tone, new Edit("style", "Tone", "mine"), FactView.class);
        seedMessage(conversation, 3, "user", "Be formal from now on " + after, "done");
        seedMessage(conversation, 4, "assistant", "Sure " + after, "done");
        slots.script(before, toneUpdate("stale"));
        slots.script(elsewhere, toneUpdate("stale"));
        slots.script(after, toneUpdate("formal"));

        learn(conversation);
        assertThat(list(token).items()).extracting(FactView::value).containsExactly("mine");

        learn(conversation);
        assertThat(list(token).items()).extracting(FactView::value).containsExactly("formal");

        // The present text is learned by now; the edit it replaced still outranks what was said before it.
        learn(other);
        assertThat(list(token).items()).extracting(FactView::value).containsExactly("formal");
        assertThat(versions(token, tone)).extracting(Version::value).containsExactly("mine", "friendly");
    }

    @Test
    void messagesOlderThanARestoreNeverUndoIt() {
        UserView lan = member("control-restore-order");
        String token = login(lan.email());
        UUID tone = fact(lan.id(), "tone", "Tone", "friendly");
        String marker = marker();
        UUID conversation = talk(lan.id(), marker);
        edit(token, tone, new Edit("style", "Tone", "calm"), FactView.class);
        restore(token, tone, 1, FactView.class);
        slots.script(marker, ChatTestConfig.ScriptedSlots.answered(
                "{\"ops\":[{\"op\":\"delete\",\"factKey\":\"tone\"}]}"));

        learn(conversation);

        assertThat(list(token).items()).extracting(FactView::value).containsExactly("friendly");
    }

    // ---- the member's switch --------------------------------------------------------------------------------

    @Test
    void switchedOffNothingIsLearnedOrUsedAndTheFactsStay() {
        UserView lan = member("control-off");
        String token = login(lan.email());
        fact(lan.id(), "shop", "Shop", "Lan Coffee");
        assertThat(list(token).memberEnabled()).isTrue();
        UUID thread = conversation(lan.id(), "Thread");
        assertThat(instructionOfATurn(token, thread)).contains("- Shop: Lan Coffee");
        assertThat(dueAt(thread)).isTrue();

        assertThat(remember(token, false).getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(dueAt(thread)).isFalse();
        assertThat(instructionOfATurn(token, thread)).doesNotContain("Lan Coffee");
        assertThat(dueAt(thread)).isFalse();
        FactList kept = list(token);
        assertThat(kept.memberEnabled()).isFalse();
        assertThat(kept.enabled()).isTrue();
        assertThat(kept.items()).extracting(FactView::value).containsExactly("Lan Coffee");
        assertThat(claim(thread)).isZero();

        remember(token, true);
        assertThat(dueAt(thread)).isFalse();
        assertThat(jdbcTemplate.queryForObject("SELECT memory_through_seq = next_seq - 1 FROM chat_conversation "
                + "WHERE id = ?", Boolean.class, thread)).isTrue();
        assertThat(instructionOfATurn(token, thread)).contains("- Shop: Lan Coffee");
    }

    @Test
    void switchingOffDiscardsThePassInFlight() throws InterruptedException {
        UserView lan = member("control-off-race");
        String token = login(lan.email());
        String marker = marker();
        UUID conversation = talk(lan.id(), marker);
        slots.script(marker, ChatTestConfig.ScriptedSlots.answered(
                "{\"ops\":[{\"op\":\"add\",\"factKey\":\"shop\",\"label\":\"Shop\",\"value\":\"Lan Coffee\"}]}"));
        ChatTestConfig.ScriptedSlots.Hold hold = slots.hold(marker);
        long finished = job.finished();
        assertThat(claim(conversation)).isEqualTo(1);
        assertThat(hold.entered.await(10, TimeUnit.SECONDS)).isTrue();

        remember(token, false);
        hold.release();
        await().atMost(WAIT).until(() -> job.finished() > finished);

        assertThat(list(token).items()).isEmpty();
    }

    @Test
    void oneMembersSwitchLeavesAnotherMembersMemoryOn() {
        String lanToken = login(member("control-switch-lan").email());
        String binhToken = login(member("control-switch-binh").email());

        remember(lanToken, false);

        assertThat(list(lanToken).memberEnabled()).isFalse();
        assertThat(list(binhToken).memberEnabled()).isTrue();
        assertThat(restTemplate.exchange(MEMORY + "/settings", HttpMethod.PUT,
                new HttpEntity<>(Map.of(), bearer(lanToken)), Problem.class).getBody().errors())
                .containsOnlyKeys("enabled");
    }

    // ---- helpers --------------------------------------------------------------------------------------------

    private static String marker() {
        return "mk" + UUID.randomUUID().toString().replace("-", "");
    }

    private UUID talk(UUID owner, String marker) {
        UUID id = conversation(owner, marker);
        seedMessage(id, 1, "user", "My shop is called Lan Coffee " + marker, "done");
        seedMessage(id, 2, "assistant", "Nice " + marker, "done");
        return id;
    }

    private static LlmJsonResult toneUpdate(String value) {
        return ChatTestConfig.ScriptedSlots.answered("{\"ops\":[{\"op\":\"update\",\"factKey\":\"tone\","
                + "\"label\":\"Tone\",\"value\":\"" + value + "\"}]}");
    }

    private int claim(UUID conversation) {
        Instant now = Instant.now();
        due.markDue(conversation, now);
        return job.runDue(now.plus(properties.debounce()).plusSeconds(1));
    }

    private void learn(UUID conversation) {
        long finished = job.finished();
        assertThat(claim(conversation)).isEqualTo(1);
        await().atMost(WAIT).until(() -> job.finished() > finished);
    }

    private UUID fact(UUID owner, String key, String label, String value) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO chat_memory_fact (id, owner_id, fact_key, label, value) "
                + "VALUES (?, ?, ?, ?, ?)", id, owner, key, label, value);
        return id;
    }

    private boolean dueAt(UUID conversation) {
        return jdbcTemplate.queryForObject("SELECT memory_due_at IS NOT NULL FROM chat_conversation WHERE id = ?",
                Boolean.class, conversation);
    }

    private String instructionOfATurn(String token, UUID conversation) {
        stub.requests.clear();
        Sent sent = sendOk(token, conversation, "hello");
        await().atMost(WAIT).untilAsserted(() -> assertThat(status(sent.assistantMessageId())).isEqualTo("done"));
        await().atMost(WAIT).until(runner::idle);
        return stub.requests.getFirst().systemInstruction();
    }

    private FactList list(String token) {
        return restTemplate.exchange(MEMORY, HttpMethod.GET, new HttpEntity<>(bearer(token)), FactList.class)
                .getBody();
    }

    private <T> ResponseEntity<T> edit(String token, UUID id, Edit body, Class<T> type) {
        return restTemplate.exchange(MEMORY + "/" + id, HttpMethod.PUT, new HttpEntity<>(body, bearer(token)), type);
    }

    private List<Version> versions(String token, UUID id) {
        return Arrays.asList(restTemplate.exchange(MEMORY + "/" + id + "/versions", HttpMethod.GET,
                new HttpEntity<>(bearer(token)), Version[].class).getBody());
    }

    private <T> ResponseEntity<T> restore(String token, UUID id, int version, Class<T> type) {
        return restTemplate.exchange(MEMORY + "/" + id + "/versions/" + version + "/restore", HttpMethod.POST,
                new HttpEntity<>(bearer(token)), type);
    }

    private ResponseEntity<Export> export(String token) {
        return restTemplate.exchange(MEMORY + "/export", HttpMethod.GET, new HttpEntity<>(bearer(token)),
                Export.class);
    }

    private ResponseEntity<String> remember(String token, boolean enabled) {
        return restTemplate.exchange(MEMORY + "/settings", HttpMethod.PUT,
                new HttpEntity<>(Map.of("enabled", enabled), bearer(token)), String.class);
    }
}
