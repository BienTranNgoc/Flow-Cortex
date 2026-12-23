package com.flowcortex.app.chat;

import static com.flowcortex.app.chat.ChatTestConfig.StubChatClient.failed;
import static com.flowcortex.app.chat.ChatTestConfig.StubChatClient.finished;
import static com.flowcortex.app.chat.ChatTestConfig.StubChatClient.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.app.llm.OllamaTextSeed;
import com.flowcortex.llm.api.LlmChatOutcome;
import com.flowcortex.llm.api.LlmChatRequest;
import com.flowcortex.user.api.UserView;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** The chain an admin sets, the model a turn then runs on and the usage row it leaves. */
@ChatIt
class ChatChainIT extends ChatItSupport {

    private static final String PATH = "/api/v1/admin/ai/chat-chain";
    private static final String LITE = "gemini-3.5-flash-lite";
    private static final String FLASH = "gemini-3.8-flash";

    @BeforeEach
    @AfterEach
    void noChainAndNothingCooling() {
        jdbcTemplate.update("DELETE FROM llm_slot_chain");
        jdbcTemplate.update("DELETE FROM llm_model_cooldown");
    }

    /** The prices the migration seeds; another IT class of the shared database may have removed them. */
    private void seedFlashPrices() {
        jdbcTemplate.update("DELETE FROM rate_card WHERE rate_card_ref = 'text' AND model_key = ?", FLASH);
        jdbcTemplate.update("INSERT INTO rate_card (id, rate_card_ref, pricing_unit, provider_key, model_key, "
                + "credits_per_unit, markup_pct, effective_from) "
                + "SELECT gen_random_uuid(), 'text', p.unit, 'gemini', ?, p.credits, 0, "
                + "TIMESTAMPTZ '2026-10-18 00:00:00+00' FROM (VALUES ('per_1m_tokens_in', 2000), "
                + "('per_1m_tokens_out', 8000)) AS p (unit, credits)", FLASH);
    }

    private ResponseEntity<Map> put(String token, List<String> models) {
        return restTemplate.exchange(PATH, HttpMethod.PUT, new HttpEntity<>(Map.of("models", models), bearer(token)),
                Map.class);
    }

    private Map<String, Object> usageOf(Sent sent) {
        await().atMost(Duration.ofSeconds(10)).until(runner::idle);
        return jdbcTemplate.queryForMap("SELECT * FROM chat_turn_usage WHERE turn_id = ?",
                sent.assistantMessageId());
    }

    @Test
    void aTurnThatFellBackSumsItsRoundsAndIsPartialForTheAttemptsItGaveUp() {
        seedFlashPrices();
        assertThat(put(login(admin.email()), List.of(LITE, FLASH)).getStatusCode()).isEqualTo(HttpStatus.OK);
        UserView owner = member("chain-fallback");
        UUID conversation = conversation(owner.id(), "Thread");
        stub.script(failed());
        stub.script(failed());
        stub.script(new LlmChatOutcome.Finished("v", 88, 13,
                List.of(new LlmChatOutcome.ToolCall("list_my_runs", "{}", "sig"))));
        stub.script(finished(), text("Here."));

        Sent sent = sendOk(login(owner.email()), conversation, "my runs?");
        Map<String, Object> usage = usageOf(sent);

        assertThat(status(sent.assistantMessageId())).isEqualTo("done");
        assertThat(stub.requests).extracting(LlmChatRequest::model).containsExactly(LITE, LITE, FLASH, FLASH);
        assertThat(usage).containsEntry("member_id", owner.id()).containsEntry("conversation_id", conversation)
                .containsEntry("model_key", FLASH).containsEntry("outcome", "done").containsEntry("error_code", null)
                .containsEntry("usage_state", "partial").containsEntry("input_tokens", 100L)
                .containsEntry("output_tokens", 20L);
        assertThat((BigDecimal) usage.get("cost_credits")).isEqualByComparingTo("0.36");
    }

    @Test
    void withNoChainTheConfiguredModelAnswersAndAnUnpricedModelHasNoCost() {
        UserView owner = member("chain-default");
        UUID conversation = conversation(owner.id(), "Thread");

        Map<String, Object> usage = usageOf(sendOk(login(owner.email()), conversation, "hello"));

        assertThat(stub.requests).extracting(LlmChatRequest::model).containsExactly("gemini-3.5-flash");
        assertThat(usage).containsEntry("model_key", "gemini-3.5-flash").containsEntry("usage_state", "known")
                .containsEntry("input_tokens", 12L).containsEntry("cost_credits", null);
    }

    @Test
    void aFailureAfterTheFirstTextStaysOnItsModelAndIsRecordedAsUsageUnknown() {
        put(login(admin.email()), List.of(LITE, FLASH));
        UserView owner = member("chain-late-failure");
        UUID conversation = conversation(owner.id(), "Thread");
        stub.script(failed(), text("Half an ans"));

        Sent sent = sendOk(login(owner.email()), conversation, "hello");
        Map<String, Object> usage = usageOf(sent);

        assertThat(status(sent.assistantMessageId())).isEqualTo("failed");
        assertThat(stub.requests).extracting(LlmChatRequest::model).containsExactly(LITE);
        assertThat(usage).containsEntry("outcome", "failed").containsEntry("error_code", "upstream")
                .containsEntry("model_key", LITE).containsEntry("usage_state", "unknown")
                .containsEntry("input_tokens", null).containsEntry("output_tokens", null)
                .containsEntry("cost_credits", null);
    }

    @Test
    void aUsageRowThatCannotBeWrittenLeavesTheAnswerDone() {
        UserView owner = member("chain-ledger-down");
        UUID conversation = conversation(owner.id(), "Thread");
        jdbcTemplate.execute("ALTER TABLE chat_turn_usage RENAME TO chat_turn_usage_away");
        try {
            Sent sent = sendOk(login(owner.email()), conversation, "hello");
            await().atMost(Duration.ofSeconds(10)).until(runner::idle);

            assertThat(row(sent.assistantMessageId())).containsEntry("status", "done").containsEntry("body", "ok");
            assertThat(memberCount(owner.id())).isEqualTo(1);
        } finally {
            jdbcTemplate.execute("ALTER TABLE chat_turn_usage_away RENAME TO chat_turn_usage");
        }
    }

    @Test
    void anAdminReadsSetsAndClearsTheChainAndEachChangeIsAudited() {
        String token = login(admin.email());

        ResponseEntity<Map> set = put(token, List.of(FLASH, LITE));
        ResponseEntity<Map> read = restTemplate.exchange(PATH, HttpMethod.GET, new HttpEntity<>(bearer(token)),
                Map.class);
        ResponseEntity<Map> cleared = put(token, List.of());

        assertThat(set.getBody()).containsEntry("models", List.of(FLASH, LITE));
        assertThat(read.getBody()).containsEntry("models", List.of(FLASH, LITE))
                .containsEntry("defaultModel", "gemini-3.5-flash");
        assertThat((List<Map<String, Object>>) read.getBody().get("candidates"))
                .extracting(candidate -> candidate.get("modelKey")).containsExactly(LITE, FLASH,
                        OllamaTextSeed.DEFAULT_MODEL_KEY);
        assertThat(cleared.getBody()).containsEntry("models", List.of());
        List<Map<String, Object>> audit = jdbcTemplate.queryForList("SELECT resource_id, status, "
                + "change_summary::text AS summary FROM admin_audit_event WHERE actor_user_id = ? "
                + "AND action = 'chat_chain.update' ORDER BY occurred_at", admin.id());
        assertThat(audit).hasSize(2);
        assertThat(audit.getFirst()).containsEntry("resource_id", "chat").containsEntry("status", "success");
        assertThat((String) audit.getFirst().get("summary")).contains(FLASH, LITE);
    }

    @Test
    void aModelThatCannotCallToolsATooLongChainAndAMissingListAreBadRequests() {
        String token = login(admin.email());

        ResponseEntity<Map> notEligible = put(token, List.of("ollama/qwen2.5:3b"));
        ResponseEntity<Map> tooLong = put(token, List.of("a", "b", "c", "d", "e", "f"));
        ResponseEntity<Map> missing = restTemplate.exchange(PATH, HttpMethod.PUT,
                new HttpEntity<>(Map.of(), bearer(token)), Map.class);

        for (ResponseEntity<Map> refused : List.of(notEligible, tooLong, missing)) {
            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat((Map<String, Object>) refused.getBody().get("errors")).containsKey("models");
        }
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM llm_slot_chain", Integer.class)).isZero();
    }

    @Test
    void aMemberAndAnAnonymousCallerMayNeitherReadNorSetTheChain() {
        String token = login(member("chain-member").email());

        ResponseEntity<Map> read = restTemplate.exchange(PATH, HttpMethod.GET, new HttpEntity<>(bearer(token)),
                Map.class);
        ResponseEntity<Map> anonymous = restTemplate.getForEntity(PATH, Map.class);

        assertThat(read.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(put(token, List.of(FLASH)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(anonymous.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM llm_slot_chain", Integer.class)).isZero();
    }
}
