package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.connector.application.slack.SlackWebhookApi;
import com.flowcortex.connector.application.telegram.TelegramBotApi;
import com.flowcortex.jobs.api.ClusterJob;
import com.flowcortex.mail.api.MailOutcome;
import com.flowcortex.mail.api.Mailer;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowView;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;

/**
 * The delivery steps through the real engine, guards, connections and ledger; only the calls that leave the
 * application are mocked, so no message is ever sent.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.connectors.telegram.enabled=true",
        "flowcortex.connectors.slack.enabled=true",
        "flowcortex.workflow.delivery.telegram-enabled=true",
        "flowcortex.workflow.delivery.email-enabled=true",
        "flowcortex.workflow.delivery.email-daily-limit=2",
        "flowcortex.workflow.delivery.slack-enabled=true",
        "flowcortex.workflow.schedules.enabled=true",
        "flowcortex.workflow.batch.dispatch-enabled=true",
        "flowcortex.workflow.batch.dispatch-interval=PT0.2S",
        "flowcortex.jobs.runner.enabled=true",
        "flowcortex.jobs.poll-interval=100ms",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@DirtiesContext
@AutoConfigureTestRestTemplate
class DeliveryStepsIT extends AbstractWorkflowHttpIT {

    private static final String WEBHOOK = "https://hooks.slack.com/services/T0AAA/B0BBB/testOnlyNotReal";
    private static final String BOT_TOKEN = "123456789:AAEabcdefghijklmnopqrstuvwxyz0123456";

    @TestConfiguration
    static class NothingLeavesTheTest {

        @Bean
        @Primary
        TelegramBotApi mockTelegram() {
            return Mockito.mock(TelegramBotApi.class);
        }

        @Bean
        @Primary
        SlackWebhookApi mockSlack() {
            return Mockito.mock(SlackWebhookApi.class);
        }

        @Bean
        @Primary
        Mailer mockMailer() {
            return Mockito.mock(Mailer.class);
        }
    }

    @Autowired
    private TelegramBotApi telegram;

    @Autowired
    private SlackWebhookApi slack;

    @Autowired
    private Mailer mailer;

    @Autowired
    private JdbcTemplate db;

    @Autowired
    private List<ClusterJob> clusterJobs;

    @BeforeEach
    void everyServiceAnswersThatItPosted() {
        Mockito.reset(telegram, slack, mailer);
        when(telegram.getMe(any())).thenReturn(ok(Map.of("id", 9L, "username", "nodi_bot")));
        when(telegram.getUpdates(any())).thenReturn(ok(List.of()));
        when(telegram.send(any(), any(), any())).thenReturn(ok(Map.of("message_id", 5)));
        when(slack.post(any(), any())).thenReturn(new SlackWebhookApi.Reply(200, null));
        when(mailer.available()).thenReturn(true);
        when(mailer.send(any())).thenReturn(MailOutcome.SENT);
    }

    private static TelegramBotApi.Reply ok(Object result) {
        return new TelegramBotApi.Reply(true, 0, null, null, result);
    }

    private WorkflowView deliver(UserView author, String type) {
        return newWorkflow(author.id(), true, new NewWorkflowStep("Send", type, null, null));
    }

    private ResponseEntity<String> start(String token, WorkflowView workflow) {
        return post("/api/v1/workflows/" + workflow.id() + "/runs", token, Map.of("input", "Hi <!here>"),
                String.class);
    }

    private RunView run(UserView user, String token, WorkflowView workflow) {
        ResponseEntity<StartedRun> started = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                Map.of("input", "Hi <!here>"), StartedRun.class);
        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.OK);
        return awaitTerminal(user.id(), started.getBody().id());
    }

    record StartedRun(UUID id) {
    }

    private void connectSlack(String token) {
        ResponseEntity<String> connected = post("/api/v1/connectors/slack/connect", token,
                Map.of("webhookUrl", WEBHOOK, "label", "#ops"), String.class);
        assertThat(connected.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(connected.getBody()).contains("#ops").doesNotContain("hooks.slack.com");
    }

    @Test
    void theWebhookIsStoredEncryptedAndNeverComesBack() {
        UserView user = newUser("slack-secret");
        String token = loginAs(user);
        connectSlack(token);

        assertThat(get("/api/v1/connectors", token, String.class).getBody()).contains("#ops")
                .doesNotContain("testOnlyNotReal");
        assertThat(db.queryForList("SELECT c::text FROM connector_auth c WHERE c.user_id = ?", String.class,
                user.id())).hasSize(1).noneMatch(row -> row.contains("testOnlyNotReal"));
        assertThat(post("/api/v1/connectors/slack/connect", token, Map.of("webhookUrl", "https://evil.test/x"),
                String.class).getStatusCode().is4xxClientError()).isTrue();
        assertThat(post("/api/v1/connectors/slack/connect", null, Map.of("webhookUrl", WEBHOOK), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void onlyTheOwnerOfAWorkflowSendsWithIt() {
        UserView author = newUser("slack-author");
        String authorToken = loginAs(author);
        UserView runner = newUser("slack-runner");
        String token = loginAs(runner);
        connectSlack(authorToken);
        connectSlack(token);

        for (String type : List.of("slack.deliver", "telegram.deliver", "email.deliver")) {
            WorkflowView workflow = deliver(author, type);
            ResponseEntity<String> direct = start(token, workflow);
            assertThat(direct.getStatusCode()).as(type).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
            assertThat(direct.getBody()).as(type).contains("CONNECTOR_STEP_NOT_OWNER");
            ResponseEntity<String> batch = createBatch(token, workflow);
            assertThat(batch.getStatusCode()).as(type).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
            assertThat(batch.getBody()).as(type).contains("CONNECTOR_STEP_NOT_OWNER");
        }
        assertThat(db.queryForObject("SELECT count(*) FROM workflow_run WHERE owner_id = ?", Integer.class,
                runner.id())).isZero();
        verify(slack, never()).post(any(), any());

        assertThat(run(author, authorToken, deliver(author, "slack.deliver")).status()).isEqualTo("completed");
        verify(slack).post(eq(URI.create(WEBHOOK)), Mockito.argThat(body ->
                "Hi &lt;!here&gt;".equals(body.get("text"))));
        assertThat(db.queryForObject("SELECT status FROM workflow_delivery WHERE owner_id = ?", String.class,
                author.id())).isEqualTo("sent");
    }

    @Test
    void aPublicWorkflowCannotSendThroughACalledOne() {
        UserView author = newUser("slack-caller-author");
        UserView runner = newUser("slack-caller-runner");
        String token = loginAs(runner);
        connectSlack(token);

        for (WorkflowView called : List.of(deliver(author, "slack.deliver"), deliver(runner, "slack.deliver"))) {
            RunView run = run(runner, token, newWorkflow(author.id(), true, call(called)));
            assertThat(run.steps().getFirst().errorCode()).isEqualTo("workflow_call_child_connector_not_owner");
        }
        verify(slack, never()).post(any(), any());

        RunView own = run(runner, token,
                newWorkflow(runner.id(), true, call(deliver(runner, "slack.deliver"))));
        assertThat(own.status()).isEqualTo("completed");
        verify(slack).post(any(), any());
    }

    private static NewWorkflowStep call(WorkflowView called) {
        return new NewWorkflowStep("Call", "workflow.call", null, "{\"workflowId\":\"" + called.id() + "\"}");
    }

    @Test
    void runningAgainFromASentStepNeedsAConfirmation() {
        UserView user = newUser("slack-again");
        String token = loginAs(user);
        connectSlack(token);
        RunView first = run(user, token, deliver(user, "slack.deliver"));
        String path = "/api/v1/runs/" + first.id() + "/retry";

        ResponseEntity<String> asked = post(path, token, Map.of("fromStepOrder", 1), String.class);
        assertThat(asked.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(asked.getBody()).contains("DELIVERY_REPEAT_UNCONFIRMED").contains("already sent");
        verify(slack, times(1)).post(any(), any());

        ResponseEntity<StartedRun> confirmed = post(path, token,
                Map.of("fromStepOrder", 1, "acknowledgeRepeat", true), StartedRun.class);
        assertThat(confirmed.getStatusCode()).isEqualTo(HttpStatus.OK);
        RunView second = awaitTerminal(user.id(), confirmed.getBody().id());
        assertThat(second.steps().getFirst().output()).contains("\"repeat\":true");
        verify(slack, times(2)).post(any(), any());
    }

    record Batch(UUID id, String status) {
    }

    private ResponseEntity<String> createBatch(String token, WorkflowView workflow) {
        return post("/api/v1/workflows/" + workflow.id() + "/batches", token, Map.of("rows", List.of("one")),
                String.class);
    }

    private void awaitFinished(String token, UUID batchId) {
        long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        String status;
        do {
            LockSupport.parkNanos(Duration.ofMillis(100).toNanos());
            status = get("/api/v1/batches/" + batchId, token, Batch.class).getBody().status();
        } while ("running".equals(status) && System.nanoTime() < end);
        assertThat(status).startsWith("completed");
    }

    /** The database is shared: rows other tests left open would fill the cluster's cap, and this batch never start. */
    private void closeOpenBatches() {
        db.update("UPDATE batch_run SET status = CASE WHEN status IN ('running', 'paused') THEN 'cancelled' "
                + "ELSE status END, finished_at = now(), lease_token = NULL, lease_until = NULL "
                + "WHERE finished_at IS NULL");
        db.update("UPDATE batch_run_row SET status = 'cancelled', finished_at = now() "
                + "WHERE status IN ('pending', 'starting', 'running')");
    }

    @Test
    void retryingABatchWhoseSendWasUnclearNeedsAConfirmation() {
        closeOpenBatches();
        UserView user = newUser("slack-batch");
        String token = loginAs(user);
        connectSlack(token);
        when(slack.post(any(), any())).thenReturn(new SlackWebhookApi.Reply(502, null),
                new SlackWebhookApi.Reply(200, null));
        UUID batch = post("/api/v1/workflows/" + deliver(user, "slack.deliver").id() + "/batches", token,
                Map.of("rows", List.of("one")), Batch.class).getBody().id();
        awaitFinished(token, batch);

        ResponseEntity<String> asked = post("/api/v1/batches/" + batch + "/retry", token, null, String.class);
        assertThat(asked.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(asked.getBody()).contains("DELIVERY_REPEAT_UNCONFIRMED").contains("may have sent");

        ResponseEntity<Batch> confirmed = post("/api/v1/batches/" + batch + "/retry", token,
                Map.of("acknowledgeRepeat", true), Batch.class);
        assertThat(confirmed.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        awaitFinished(token, confirmed.getBody().id());
        assertThat(db.queryForObject("SELECT s.output FROM batch_run_row r JOIN run_step s ON s.run_id = r.run_id "
                + "WHERE r.batch_id = ?", String.class, confirmed.getBody().id())).contains("\"mayRepeat\":true");
        verify(slack, times(2)).post(any(), any());
    }

    /** The first step keeps one answer and the second sends the other, so both features meet in every run of it. */
    private WorkflowView formThatDelivers(UserView user, String token) {
        WorkflowView workflow = newWorkflow(user.id(), false, new NewWorkflowStep("Keep", "echo", null, null),
                new NewWorkflowStep("Send", "slack.deliver", null, null));
        Map<String, Object> note = Map.of("key", "note", "label", "Note", "type", "short_text", "required", true);
        Map<String, Object> tone = Map.of("key", "tone", "label", "Tone", "type", "short_text", "required", false);
        ResponseEntity<String> set = put("/api/v1/workflows/" + workflow.id() + "/input-form", token,
                Map.of("fields", List.of(note, tone)));
        assertThat(set.getStatusCode()).as(set.getBody()).isEqualTo(HttpStatus.OK);
        db.update("UPDATE workflow_step SET input_ref = CASE step_order WHEN 1 THEN '{input:tone}' "
                + "ELSE '{input:note}' END WHERE workflow_id = ?", workflow.id());
        return workflow;
    }

    private Map<String, Object> answersOf(UUID runId) {
        return db.queryForMap("SELECT input_values ->> 'note' AS note, input_values ->> 'tone' AS tone "
                + "FROM workflow_run WHERE id = ?", runId);
    }

    @Test
    void retryingABatchOfAFormAsksBeforeSendingAgainAndKeepsTheAnswers() {
        closeOpenBatches();
        UserView user = newUser("slack-form-batch");
        String token = loginAs(user);
        connectSlack(token);
        when(slack.post(any(), any())).thenReturn(new SlackWebhookApi.Reply(502, null),
                new SlackWebhookApi.Reply(200, null));
        ResponseEntity<Batch> created = post("/api/v1/workflows/" + formThatDelivers(user, token).id() + "/batches",
                token, Map.of("rows", List.of("tone\tnote", "\tGreen tea")), Batch.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        awaitFinished(token, created.getBody().id());
        String retry = "/api/v1/batches/" + created.getBody().id() + "/retry";

        ResponseEntity<String> asked = post(retry, token, null, String.class);
        assertThat(asked.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(asked.getBody()).contains("DELIVERY_REPEAT_UNCONFIRMED");
        verify(slack, times(1)).post(any(), any());

        ResponseEntity<Batch> confirmed = post(retry, token, Map.of("acknowledgeRepeat", true), Batch.class);
        assertThat(confirmed.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        awaitFinished(token, confirmed.getBody().id());
        Map<String, Object> row = db.queryForMap("SELECT r.input, r.run_id, b.form_input, s.output "
                + "FROM batch_run_row r JOIN batch_run b ON b.id = r.batch_id "
                + "JOIN run_step s ON s.run_id = r.run_id AND s.step_order = 2 WHERE b.id = ?",
                confirmed.getBody().id());
        assertThat(row).containsEntry("input", "{\"note\":\"Green tea\"}").containsEntry("form_input", true);
        assertThat((String) row.get("output")).contains("\"mayRepeat\":true");
        assertThat(answersOf((UUID) row.get("run_id"))).containsEntry("note", "Green tea").containsEntry("tone", null);
        verify(slack, times(2)).post(any(), Mockito.argThat(body -> "Green tea".equals(body.get("text"))));
    }

    @Test
    void runningAFormAgainFromItsSentStepAsksAndSendsTheSameAnswer() {
        UserView user = newUser("slack-form-again");
        String token = loginAs(user);
        connectSlack(token);
        ResponseEntity<StartedRun> started = post("/api/v1/workflows/" + formThatDelivers(user, token).id() + "/runs",
                token, Map.of("values", Map.of("note", "Green tea", "tone", "warm")), StartedRun.class);
        RunView first = awaitTerminal(user.id(), started.getBody().id());
        assertThat(first.status()).isEqualTo("completed");
        String path = "/api/v1/runs/" + first.id() + "/retry";

        ResponseEntity<String> asked = post(path, token, Map.of("fromStepOrder", 2), String.class);
        assertThat(asked.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(asked.getBody()).contains("DELIVERY_REPEAT_UNCONFIRMED");

        ResponseEntity<StartedRun> confirmed = post(path, token,
                Map.of("fromStepOrder", 2, "acknowledgeRepeat", true), StartedRun.class);
        assertThat(confirmed.getStatusCode()).isEqualTo(HttpStatus.OK);
        RunView second = awaitTerminal(user.id(), confirmed.getBody().id());
        assertThat(second.steps().get(0).output()).isEqualTo("warm");
        assertThat(second.steps().get(1).output()).contains("\"repeat\":true");
        assertThat(answersOf(second.id())).isEqualTo(answersOf(first.id())).containsEntry("note", "Green tea");
        assertThat(db.queryForObject("SELECT reused_from_step_id FROM run_step WHERE run_id = ? AND step_order = 1",
                UUID.class, second.id())).isEqualTo(first.steps().getFirst().id());
        verify(slack, times(2)).post(any(), Mockito.argThat(body -> "Green tea".equals(body.get("text"))));
    }

    @Test
    void aStepWithNowhereToSendStopsABatchAndPausesASchedule() {
        UserView user = newUser("slack-unready");
        String token = loginAs(user);
        WorkflowView workflow = deliver(user, "slack.deliver");
        String schedule = "/api/v1/workflows/" + workflow.id() + "/schedule";
        Map<String, String> daily = Map.of("frequency", "daily", "time", "08:00");

        ResponseEntity<String> batch = createBatch(token, workflow);
        assertThat(batch.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(batch.getBody()).contains("DELIVERY_NOT_READY");
        assertThat(put(schedule, token, daily).getBody()).contains("DELIVERY_NOT_READY");

        connectSlack(token);
        assertThat(put(schedule, token, daily).getStatusCode()).isEqualTo(HttpStatus.OK);
        db.update("DELETE FROM connector_auth WHERE user_id = ?", user.id());
        db.update("UPDATE workflow_schedule SET next_run_at = now() - interval '1 minute' WHERE workflow_id = ?",
                workflow.id());
        clusterJobs.stream().filter(job -> "workflow.schedule-tick".equals(job.name())).findFirst().orElseThrow()
                .run();

        assertThat(get(schedule, token, String.class).getBody()).contains("\"pauseReason\":\"deliveryNotReady\"");
        verify(slack, never()).post(any(), any());
    }

    private ResponseEntity<String> put(String path, String token, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return restTemplate.exchange(path, HttpMethod.PUT, new HttpEntity<>(body, headers), String.class);
    }

    @Test
    void withoutAMailTransportNothingStartsAndNoSendIsCounted() {
        UserView user = newUser("email-no-transport");
        String token = loginAs(user);
        WorkflowView workflow = deliver(user, "email.deliver");
        when(mailer.available()).thenReturn(false);

        assertThat(start(token, workflow).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(createBatch(token, workflow).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(db.queryForObject("SELECT count(*) FROM workflow_delivery WHERE owner_id = ?", Integer.class,
                user.id())).isZero();
        verify(mailer, never()).send(any());
    }

    @Test
    void telegramNeedsADefaultChatThenSendsThere() {
        UserView user = newUser("telegram-deliver");
        String token = loginAs(user);
        WorkflowView workflow = deliver(user, "telegram.deliver");
        assertThat(post("/api/v1/connectors/telegram/connect", token, Map.of("botToken", BOT_TOKEN), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(start(token, workflow).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);

        db.update("UPDATE connector_auth SET metadata = metadata || '{\"defaultChatId\": 42}' WHERE user_id = ?",
                user.id());
        RunView run = run(user, token, workflow);

        assertThat(run.status()).isEqualTo("completed");
        verify(telegram).send(eq(BOT_TOKEN), eq("sendMessage"), Mockito.argThat(body ->
                Long.valueOf(42).equals(body.get("chat_id")) && "Hi &lt;!here&gt;".equals(body.get("text"))));
    }

    @Test
    void anUnclearSendIsNamedAndTheRetryThatSendsAgainSaysSo() {
        UserView user = newUser("slack-unclear");
        String token = loginAs(user);
        connectSlack(token);
        when(slack.post(any(), any())).thenReturn(new SlackWebhookApi.Reply(502, null),
                new SlackWebhookApi.Reply(200, null));

        RunView failed = run(user, token, deliver(user, "slack.deliver"));
        assertThat(failed.steps().getFirst().errorCode()).isEqualTo("delivery_unclear");

        RunView retried = retry(user, token, failed);
        assertThat(retried.status()).isEqualTo("completed");
        assertThat(retried.steps().getFirst().output()).contains("\"mayRepeat\":true");
        verify(slack, times(2)).post(any(), any());
    }

    @Test
    void anAttemptThatDiedWhileSendingIsNotRepeatedSilently() {
        UserView user = newUser("slack-died");
        String token = loginAs(user);
        connectSlack(token);
        when(slack.post(any(), any())).thenReturn(new SlackWebhookApi.Reply(404, null),
                new SlackWebhookApi.Reply(200, null));
        RunView failed = run(user, token, deliver(user, "slack.deliver"));
        assertThat(failed.steps().getFirst().errorCode()).isEqualTo("connector_refused");
        db.update("UPDATE workflow_delivery SET status = 'sending', finished_at = NULL WHERE owner_id = ?",
                user.id());

        RunView second = retry(user, token, failed);
        assertThat(second.steps().getFirst().errorCode()).isEqualTo("delivery_unclear");
        verify(slack, times(1)).post(any(), any());

        RunView third = retry(user, token, second);
        assertThat(third.status()).isEqualTo("completed");
        assertThat(third.steps().getFirst().output()).contains("\"mayRepeat\":true");
    }

    @Test
    void emailGoesToTheRunnerAndStopsAtTheDailyLimit() {
        UserView user = newUser("email-limit");
        String token = loginAs(user);
        WorkflowView workflow = deliver(user, "email.deliver");

        assertThat(run(user, token, workflow).status()).isEqualTo("completed");
        assertThat(run(user, token, workflow).status()).isEqualTo("completed");
        RunView third = run(user, token, workflow);

        assertThat(third.steps().getFirst().errorCode()).isEqualTo("delivery_daily_limit");
        verify(mailer, times(2)).send(Mockito.argThat(mail -> user.email().equals(mail.to())));

        db.update("UPDATE app_user SET email_confirmed_at = NULL WHERE id = ?", user.id());
        assertThat(start(token, workflow).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
    }

    private RunView retry(UserView user, String token, RunView failed) {
        ResponseEntity<String> response = post("/api/v1/runs/" + failed.id() + "/steps/"
                + failed.steps().getFirst().id() + "/retry", token, null, String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return awaitTerminal(user.id(), failed.id());
    }
}
