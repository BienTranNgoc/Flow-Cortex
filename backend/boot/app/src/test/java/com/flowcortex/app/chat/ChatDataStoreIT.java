package com.flowcortex.app.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.WorkflowService;
import com.flowcortex.workflow.api.WorkflowView;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/** A run a member confirms in chat is refused another member's unmarked data-store entry. */
@ChatIt
@SuppressWarnings("rawtypes")
class ChatDataStoreIT extends ChatItSupport {

    private static final String SECRET = "token-7391-private";
    private static final Duration WAIT = Duration.ofSeconds(15);

    @Autowired
    private WorkflowService workflowService;

    @Test
    void aConfirmedCardRunIsRefusedTheEntryAndNoAnswerHoldsItsValue() {
        WorkflowView workflow = workflowService.createWorkflow(admin.id(), "chat-data-" + UUID.randomUUID(), true,
                List.of(new NewWorkflowStep("read", "echo", "{data:notes}")));
        jdbcTemplate.update("INSERT INTO workflow_data_store (id, workflow_id, key, data_type, value, size_bytes, "
                + "created_at, updated_at) VALUES (?, ?, 'notes', 'text', ?::jsonb, 20, now(), now())",
                UUID.randomUUID(), workflow.id(), "\"" + SECRET + "\"");
        UserView member = member("chat-data");
        await().atMost(WAIT).until(() -> jdbcTemplate.queryForObject(
                "SELECT count(*) FROM credit_wallet WHERE user_id = ?", Long.class, member.id()) == 1);
        jdbcTemplate.update("UPDATE credit_wallet SET balance = 1000 WHERE user_id = ?", member.id());
        String token = login(member.email());
        UUID conversation = conversation(member.id(), "Thread");
        UUID card = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO chat_message (id, conversation_id, seq, role, kind, payload, status) "
                + "SELECT ?, id, next_seq, 'assistant', 'card', ?::jsonb, 'done' FROM chat_conversation WHERE id = ?",
                card, "{\"type\":\"run\",\"workflowId\":\"" + workflow.id() + "\",\"workflowName\":\"Notes\","
                + "\"uploads\":[],\"input\":\"x\",\"adVideo\":null,\"estimatedCredits\":10,\"state\":\"pending\","
                + "\"runId\":null}", conversation);
        jdbcTemplate.update("UPDATE chat_conversation SET next_seq = next_seq + 1 WHERE id = ?", conversation);

        ResponseEntity<Map> confirmed = restTemplate.exchange(BASE + "/" + conversation + "/cards/" + card
                + "/confirm", HttpMethod.POST, new HttpEntity<>(bearer(token)), Map.class);

        assertThat(confirmed.getStatusCode().value()).as("%s", confirmed.getBody()).isEqualTo(200);
        UUID run = UUID.fromString((String) confirmed.getBody().get("runId"));
        await().atMost(WAIT).until(() -> "error".equals(jdbcTemplate.queryForObject(
                "SELECT status FROM workflow_run WHERE id = ?", String.class, run)));
        assertThat(jdbcTemplate.queryForObject("SELECT error_code FROM run_step WHERE run_id = ?", String.class, run))
                .isEqualTo("data_store_key_not_found");
        for (String path : List.of("/api/v1/runs/" + run, BASE + "/" + conversation + "/messages")) {
            ResponseEntity<String> answer = restTemplate.exchange(path, HttpMethod.GET,
                    new HttpEntity<>(bearer(token)), String.class);
            assertThat(answer.getStatusCode().value()).as(path).isEqualTo(200);
            assertThat(answer.getBody()).as(path).contains(run.toString()).doesNotContain(SECRET);
        }
    }
}
