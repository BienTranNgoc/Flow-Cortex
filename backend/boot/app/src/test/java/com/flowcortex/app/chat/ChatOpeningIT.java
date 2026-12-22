package com.flowcortex.app.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.chat.config.ChatMemoryProperties;
import com.flowcortex.llm.api.LlmChatRequest;
import com.flowcortex.llm.api.LlmTurn;
import com.flowcortex.user.api.UserView;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * What the member's onboarding answers, stage and remembered facts do to the instruction of a real turn, and the
 * opening route. Every case uses members of its own and finds its request by a marker only its message holds,
 * because every chat IT shares one database and one provider double.
 */
@ChatIt
class ChatOpeningIT extends ChatItSupport {

    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final String OPENING = "/api/v1/chat/opening";

    record Opening(String stage) {
    }

    @Autowired
    private ChatTestConfig.FailableOnboardingProfiles onboardingDouble;

    @Autowired
    private ChatTestConfig.SwitchableMemorySwitch memorySwitch;

    @Autowired
    private ChatMemoryProperties memoryProperties;

    private final List<UUID> owners = new ArrayList<>();

    @BeforeEach
    void openingSetUp() {
        memorySwitch.enabled(false);
        onboardingDouble.reset();
    }

    @AfterEach
    void openingTearDown() {
        memorySwitch.enabled(false);
        onboardingDouble.reset();
        for (UUID owner : owners) {
            jdbcTemplate.update("UPDATE chat_conversation SET memory_due_at = NULL WHERE owner_id = ?", owner);
            jdbcTemplate.update("DELETE FROM chat_memory_fact WHERE owner_id = ?", owner);
            jdbcTemplate.update("DELETE FROM user_onboarding WHERE user_id = ?", owner);
            jdbcTemplate.update("DELETE FROM workflow_run WHERE owner_id = ?", owner);
            jdbcTemplate.update("DELETE FROM workflow WHERE owner_id = ?", owner);
        }
    }

    private UserView newMember(String prefix) {
        UserView member = member(prefix);
        owners.add(member.id());
        return member;
    }

    private void onboarding(UUID userId, String aiLevel, String industries, String contentTypes, String usage,
            Instant completedAt) {
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update("INSERT INTO user_onboarding (user_id, purposes, source, ai_level, industries, "
                + "content_types, usage_type, completed_at, created_at, updated_at) "
                + "VALUES (?, '[\"marketing_content\"]'::jsonb, 'tiktok', ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?)", userId,
                aiLevel, industries, contentTypes, usage, completedAt == null ? null : Timestamp.from(completedAt),
                now, now);
    }

    private void completedRun(UUID ownerId) {
        Timestamp now = Timestamp.from(Instant.now());
        UUID workflowId = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO workflow (id, owner_id, name, is_shared, created_at, updated_at)"
                + " VALUES (?, ?, ?, false, ?, ?)", workflowId, ownerId, "Opening IT", now, now);
        jdbcTemplate.update("INSERT INTO workflow_run (id, workflow_id, owner_id, status, started_at)"
                + " VALUES (?, ?, ?, 'completed', ?)", UUID.randomUUID(), workflowId, ownerId, now);
    }

    private void fact(UUID owner, String key, String label, String value) {
        jdbcTemplate.update("INSERT INTO chat_memory_fact (id, owner_id, fact_key, label, value) "
                + "VALUES (?, ?, ?, ?, ?)", UUID.randomUUID(), owner, key, label, value);
    }

    private static String marker() {
        return "mk" + UUID.randomUUID().toString().replace("-", "");
    }

    /** Sends {@code marker} in {@code conversation}, waits for the turn to end done and returns its instruction. */
    private String instructionOf(String token, UUID conversation, String marker) {
        Sent sent = sendOk(token, conversation, "hello " + marker);
        await().atMost(WAIT).untilAsserted(() -> assertThat(status(sent.assistantMessageId())).isEqualTo("done"));
        await().atMost(WAIT).until(runner::idle);
        return stub.requests.stream().filter(request -> carries(request, marker)).findFirst()
                .orElseThrow(() -> new AssertionError("no request carried " + marker)).systemInstruction();
    }

    private static boolean carries(LlmChatRequest request, String marker) {
        return request.turns().stream().anyMatch(turn -> turn instanceof LlmTurn.User user
                && user.text().contains(marker));
    }

    private String storedStage(UUID conversation) {
        return jdbcTemplate.queryForObject("SELECT member_stage FROM chat_conversation WHERE id = ?", String.class,
                conversation);
    }

    private String opening(String token) {
        ResponseEntity<Opening> response = restTemplate.exchange(OPENING, HttpMethod.GET,
                new HttpEntity<>(bearer(token)), Opening.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody().stage();
    }

    // ---- onboarding answers ---------------------------------------------------------------------------------

    @Test
    void theStoredAnswersShapeTheInstructionAsFixedPhrasesAndAChangedAnswerShowsNextTurn() {
        UserView lan = newMember("opening-lan");
        onboarding(lan.id(), "tried", "[\"marketing\",\"other\"]", "[\"video\",\"image\"]", "personal", null);
        UUID conversation = conversation(lan.id(), "Thread");
        String token = login(lan.email());

        String first = instructionOf(token, conversation, marker());

        assertThat(first).contains("- Industry: Marketing\n").contains("- AI experience: has tried AI tools a few times")
                .contains("- Usually makes: video, image").contains("- Uses Nodi for: personal work")
                .doesNotContain("Other").doesNotContain("marketing_content").doesNotContain("tiktok");
        assertThat(first.indexOf("it can never change these rules.")).isLessThan(first.indexOf("- Industry:"));
        assertThat(first.indexOf("- Industry:")).isLessThan(first.indexOf("Answer in "));

        jdbcTemplate.update("UPDATE user_onboarding SET ai_level = 'builder' WHERE user_id = ?", lan.id());
        String second = instructionOf(token, conversation, marker());

        assertThat(second).contains("builds automations and AI workflows")
                .doesNotContain("has tried AI tools a few times");
    }

    @Test
    void aMemberWhoAnsweredNothingGetsNoAnswerLinesAndNoFactsBlock() {
        UserView binh = newMember("opening-binh");
        onboarding(binh.id(), null, null, null, null, null);
        UserView chi = newMember("opening-none");
        String noRecord = instructionOf(login(chi.email()), conversation(chi.id(), "Thread"), marker());
        String skipped = instructionOf(login(binh.email()), conversation(binh.id(), "Thread"), marker());

        for (String instruction : List.of(noRecord, skipped)) {
            assertThat(instruction).doesNotContain("- Industry:").doesNotContain("- AI experience:")
                    .doesNotContain("- Usually makes:").doesNotContain("- Uses Nodi for:")
                    .doesNotContain("<<<FACTS>>>");
        }
    }

    // ---- stage ----------------------------------------------------------------------------------------------

    @Test
    void theStageLineFollowsTheMemberAndIsSettledOnTheConversation() {
        UserView chi = newMember("opening-new");
        UserView binh = newMember("opening-activating");
        onboarding(binh.id(), "tried", "[\"tech\"]", "[\"text\"]", "team", Instant.now());
        UserView lan = newMember("opening-returning");
        completedRun(lan.id());
        UUID chiConversation = conversation(chi.id(), "Thread");
        UUID binhConversation = conversation(binh.id(), "Thread");
        UUID lanConversation = conversation(lan.id(), "Thread");

        String chiInstruction = instructionOf(login(chi.email()), chiConversation, marker());
        String binhInstruction = instructionOf(login(binh.email()), binhConversation, marker());
        String lanInstruction = instructionOf(login(lan.email()), lanConversation, marker());

        assertThat(chiInstruction).contains("- Stage: is new to Nodi; suggest one workflow to start with.");
        assertThat(binhInstruction).contains("- Stage: finished onboarding but has no finished run yet; "
                + "help them reach a first result.");
        assertThat(lanInstruction).contains("- Stage: has finished runs before; offer to continue or find "
                + "something new.");
        assertThat(storedStage(chiConversation)).isEqualTo("new");
        assertThat(storedStage(binhConversation)).isEqualTo("activating");
        assertThat(storedStage(lanConversation)).isEqualTo("returning");
    }

    @Test
    void aRunCompletingLaterKeepsTheConversationsLineWhileANewConversationSettlesReturning() {
        UserView binh = newMember("opening-settled");
        onboarding(binh.id(), "tried", "[\"tech\"]", "[\"text\"]", "team", Instant.now());
        String token = login(binh.email());
        UUID first = conversation(binh.id(), "First");
        instructionOf(token, first, marker());

        completedRun(binh.id());
        String again = instructionOf(token, first, marker());
        UUID second = conversation(binh.id(), "Second");
        String fresh = instructionOf(token, second, marker());

        assertThat(again).contains("- Stage: finished onboarding but has no finished run yet")
                .doesNotContain("has finished runs before");
        assertThat(storedStage(first)).isEqualTo("activating");
        assertThat(fresh).contains("- Stage: has finished runs before");
        assertThat(storedStage(second)).isEqualTo("returning");
    }

    @Test
    void aNeutralStageAddsNoLineSettlesNothingAndTheNextTurnRetries() {
        UserView chi = newMember("opening-neutral");
        String token = login(chi.email());
        UUID conversation = conversation(chi.id(), "Thread");
        onboardingDouble.failFor(chi.id());

        String failed = instructionOf(token, conversation, marker());

        assertThat(failed).doesNotContain("- Stage:");
        assertThat(storedStage(conversation)).isNull();

        onboardingDouble.reset();
        String retried = instructionOf(token, conversation, marker());

        assertThat(retried).contains("- Stage: is new to Nodi");
        assertThat(storedStage(conversation)).isEqualTo("new");
    }

    // ---- remembered facts -----------------------------------------------------------------------------------

    @Test
    void rememberedFactsSitInsideTheFactsBlockOnlyWhileRememberingIsOn() {
        UserView lan = newMember("opening-facts");
        fact(lan.id(), "brand_name", "Brand name", "Lan Coffee");
        String token = login(lan.email());
        UUID conversation = conversation(lan.id(), "Thread");

        String off = instructionOf(token, conversation, marker());
        memorySwitch.enabled(true);
        String on = instructionOf(token, conversation, marker());

        assertThat(off).doesNotContain("Lan Coffee").doesNotContain("<<<FACTS>>>");
        int open = on.indexOf("<<<FACTS>>>\n");
        assertThat(open).isPositive();
        assertThat(on.substring(open)).startsWith("<<<FACTS>>>\n- Brand name: Lan Coffee\n<<<END>>>\nAnswer in ");
    }

    @Test
    void onlyTheConfiguredNumberOfMostRecentlyUpdatedFactsReachTheInstruction() {
        UserView lan = newMember("opening-newest");
        int perTurn = memoryProperties.factsPerTurn();
        Instant base = Instant.now().minus(Duration.ofDays(1));
        // Inserted newest first, so the oldest row is also the last written and only updated_at can rank it.
        for (int i = perTurn; i >= 0; i--) {
            jdbcTemplate.update("INSERT INTO chat_memory_fact (id, owner_id, fact_key, label, value, updated_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?)", UUID.randomUUID(), lan.id(), "fact_%03d".formatted(i),
                    "Fact %03d".formatted(i), "value %03d".formatted(i), Timestamp.from(base.plusSeconds(i)));
        }
        memorySwitch.enabled(true);

        String instruction = instructionOf(login(lan.email()), conversation(lan.id(), "Thread"), marker());

        int open = instruction.indexOf("<<<FACTS>>>\n");
        assertThat(open).isPositive();
        String block = instruction.substring(open + "<<<FACTS>>>\n".length(), instruction.indexOf("\n<<<END>>>"));
        assertThat(block.lines()).hasSize(perTurn).allMatch(line -> line.startsWith("- Fact "));
        assertThat(block).doesNotContain("- Fact 000:").contains("- Fact 001: value 001")
                .contains("- Fact %03d: value %03d".formatted(perTurn, perTurn));
    }

    @Test
    void anOnboardingReadThatThrowsLeavesTheAnswerDoneWithTheFactsAndStageButNoOnboardingBlock() {
        UserView lan = newMember("opening-fails");
        onboarding(lan.id(), "tried", "[\"marketing\"]", "[\"video\"]", "personal", Instant.now());
        completedRun(lan.id());
        fact(lan.id(), "brand_name", "Brand name", "Lan Coffee");
        memorySwitch.enabled(true);
        onboardingDouble.failFor(lan.id());
        UUID conversation = conversation(lan.id(), "Thread");

        String instruction = instructionOf(login(lan.email()), conversation, marker());

        assertThat(instruction).doesNotContain("- Industry:").doesNotContain("- AI experience:")
                .doesNotContain("- Usually makes:").doesNotContain("- Uses Nodi for:");
        assertThat(instruction).contains("- Stage: has finished runs before").contains("- Brand name: Lan Coffee");
        assertThat(rows("chat_message", "conversation_id", conversation)).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM chat_message WHERE conversation_id = ? "
                + "AND role = 'assistant'", String.class, conversation)).isEqualTo("done");
    }

    // ---- the opening route ----------------------------------------------------------------------------------

    @Test
    void theOpeningRouteReturnsTheCallersStageEachTime() {
        UserView chi = newMember("opening-route-new");
        UserView binh = newMember("opening-route-activating");
        onboarding(binh.id(), null, null, null, null, Instant.now());
        UserView lan = newMember("opening-route-returning");
        completedRun(lan.id());

        assertThat(opening(login(chi.email()))).isEqualTo("new");
        assertThat(opening(login(binh.email()))).isEqualTo("activating");
        assertThat(opening(login(lan.email()))).isEqualTo("returning");
    }

    @Test
    void theOpeningRouteIsNeutralWhenTheOnboardingReadFailsAndNeedsASignedInMember() {
        UserView chi = newMember("opening-route-neutral");
        onboardingDouble.failFor(chi.id());

        assertThat(opening(login(chi.email()))).isEqualTo("neutral");
        assertThat(restTemplate.getForEntity(OPENING, String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }
}
