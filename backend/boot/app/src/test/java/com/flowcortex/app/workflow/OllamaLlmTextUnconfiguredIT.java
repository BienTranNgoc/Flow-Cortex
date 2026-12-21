package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.app.llm.OllamaTextSeed;
import com.flowcortex.llm.catalog.ModelCatalogService;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.WorkflowView;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The shipped Ollama row enabled while {@code OLLAMA_BASE_URL} is blank: a run pinned to it is refused at start
 * with 422 {@code MODEL_UNRESOLVED} naming {@code PROVIDER_UNAVAILABLE}, and nothing is charged.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.credits.enabled=true",
        "flowcortex.llm.gemini.api-key=",
        "flowcortex.llm.ollama.base-url=",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
class OllamaLlmTextUnconfiguredIT extends AbstractWorkflowHttpIT {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ModelCatalogService catalog;

    record StartRequest(String input) {
    }

    record ProblemView(int status, String detail, String code, Map<String, String> errors) {
    }

    @Test
    void aPinnedOllamaModelWithNoBaseUrlIsRefusedAtStartAndNothingIsCharged() {
        OllamaTextSeed.reseed(jdbc);
        jdbc.update("UPDATE model_catalog SET enabled = true WHERE capability = 'llm.text' AND model_key = ?",
                OllamaTextSeed.MODEL_KEY);
        jdbc.update("UPDATE capability_catalog SET enabled = true WHERE capability = 'llm.text'");
        catalog.switchCapability("llm.text", true);
        UserView member = newUser("ollama-unconfigured");
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
                "SELECT count(*) FROM credit_wallet WHERE user_id = ?", Long.class, member.id()) == 1);
        jdbc.update("UPDATE credit_wallet SET balance = 50 WHERE user_id = ?", member.id());
        WorkflowView workflow = newWorkflow(member.id(), false, new NewWorkflowStep("gen", "llm.text", null,
                "{\"prompt\":\"Hi\",\"model\":\"" + OllamaTextSeed.MODEL_KEY + "\"}"));

        ResponseEntity<ProblemView> refused = post("/api/v1/workflows/" + workflow.id() + "/runs", loginAs(member),
                new StartRequest("input"), ProblemView.class);

        assertThat(refused.getStatusCode().value()).isEqualTo(422);
        assertThat(refused.getBody().code()).isEqualTo("MODEL_UNRESOLVED");
        assertThat(refused.getBody().errors().values()).anyMatch(message -> message.contains("PROVIDER_UNAVAILABLE"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workflow_run WHERE workflow_id = ?", Long.class,
                workflow.id())).isZero();
        assertThat(jdbc.queryForObject("SELECT balance FROM credit_wallet WHERE user_id = ?", Long.class,
                member.id())).isEqualTo(50);
    }
}
