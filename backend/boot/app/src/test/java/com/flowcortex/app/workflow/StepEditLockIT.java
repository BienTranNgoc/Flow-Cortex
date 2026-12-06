package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.WorkflowView;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The capability lock (a stored step keeps its type, an iterate step its child type) and the model pin rule over
 * HTTP, on the member route and the admin route.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class StepEditLockIT extends AbstractWorkflowHttpIT {

    private static final String DRIVE_CONFIG = "{\"folderId\":\"1AbCdEfGhIjK\"}";

    @Autowired
    private JdbcTemplate jdbc;

    private UserView member(UserView admin) {
        return userService.createUser(admin.id(), uniqueEmail("lock-member"), "password123", "Member", "MEMBER");
    }

    private ResponseEntity<Map> patch(String path, String token, String language, Object body) {
        return send(HttpMethod.PATCH, path, token, language, body);
    }

    private ResponseEntity<Map> send(HttpMethod method, String path, String token, String language, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setAcceptLanguageAsLocales(List.of(Locale.forLanguageTag(language)));
        headers.setAccept(List.of(MediaType.APPLICATION_JSON, MediaType.APPLICATION_PROBLEM_JSON));
        return restTemplate.exchange(path, method, new HttpEntity<>(body, headers), Map.class);
    }

    private static String stepPath(WorkflowView workflow, int index) {
        return "/api/v1/workflows/" + workflow.id() + "/steps/" + workflow.steps().get(index).id();
    }

    private static String adminStepPath(WorkflowView workflow, int index) {
        return "/api/v1/admin/workflows/" + workflow.id() + "/steps/" + workflow.steps().get(index).id();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> errors(ResponseEntity<Map> response) {
        return (Map<String, Object>) response.getBody().get("errors");
    }

    private Map<String, Object> storedStep(WorkflowView workflow, int index) {
        return jdbc.queryForMap("SELECT name, type, config FROM workflow_step WHERE id = ?",
                workflow.steps().get(index).id());
    }

    @Test
    void aMemberCannotChangeTheTypeOfAStepAndNothingIsSaved() {
        UserView owner = member(newUser("lock-admin"));
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("Say hi", "echo", null),
                new NewWorkflowStep(null, "echo", null));
        String token = loginAs(owner);

        ResponseEntity<Map> vietnamese = patch(stepPath(workflow, 0), token, "vi", Map.of("type", "fail", "name", "x"));
        ResponseEntity<Map> english = patch(stepPath(workflow, 1), token, "en", Map.of("type", "fail"));

        assertThat(vietnamese.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(vietnamese.getBody()).containsEntry("code", "CAPABILITY_LOCKED");
        assertThat(errors(vietnamese)).containsOnlyKeys("type").containsEntry("type",
                "Không thể đổi loại của bước “Say hi” từ echo sang fail. Hãy xoá bước và thêm bước mới.");
        assertThat(english.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(errors(english)).containsEntry("type",
                "The type of step “#2” cannot change from echo to fail. Delete the step and add a new one.");
        assertThat(storedStep(workflow, 0)).containsEntry("name", "Say hi").containsEntry("type", "echo");
        assertThat(storedStep(workflow, 1)).containsEntry("type", "echo");
    }

    @Test
    void theStoredTypeSentAgainWithANewNameSaves() {
        UserView owner = member(newUser("lock-same"));
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("Say hi", "echo", null));

        ResponseEntity<Map> response =
                patch(stepPath(workflow, 0), loginAs(owner), "en", Map.of("type", "echo", "name", "Hello"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(storedStep(workflow, 0)).containsEntry("name", "Hello").containsEntry("type", "echo");
    }

    @Test
    void anIterateStepKeepsItsChildType() {
        UserView owner = member(newUser("lock-child"));
        WorkflowView workflow = newWorkflow(owner.id(), false,
                new NewWorkflowStep("Loop", "iterate", null, "{\"child\":{\"type\":\"echo\"}}"));
        String token = loginAs(owner);

        ResponseEntity<Map> refused = patch(stepPath(workflow, 0), token, "vi",
                Map.of("config", Map.of("child", Map.of("type", "tts"))));
        ResponseEntity<Map> kept = patch(stepPath(workflow, 0), token, "vi",
                Map.of("config", Map.of("child", Map.of("type", "echo"), "concurrency", 5)));

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(refused.getBody()).containsEntry("code", "CAPABILITY_LOCKED");
        assertThat(errors(refused)).containsOnlyKeys("config").containsEntry("config",
                "Không thể đổi loại bước con của bước “Loop” từ echo sang tts. Hãy xoá bước và thêm bước mới.");
        assertThat(kept.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(String.valueOf(storedStep(workflow, 0).get("config")).replace(" ", "")).contains("\"concurrency\":5").contains("echo");
    }

    @Test
    void theAdminRouteAppliesTheSameLock() {
        UserView admin = newUser("lock-admin-route");
        UserView owner = member(admin);
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("Say hi", "echo", null));

        ResponseEntity<Map> response = patch(adminStepPath(workflow, 0), loginAs(admin), "en", Map.of("type", "fail"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(response.getBody()).containsEntry("code", "CAPABILITY_LOCKED");
        assertThat(errors(response)).containsOnlyKeys("type");
        assertThat(storedStep(workflow, 0)).containsEntry("type", "echo");
    }

    @Test
    void theAuthorCheckComesBeforeTheLock() {
        UserView admin = newUser("lock-author");
        UserView owner = member(admin);
        WorkflowView workflow = newWorkflow(owner.id(), true,
                new NewWorkflowStep("Read", "drive.read", null, DRIVE_CONFIG));

        ResponseEntity<Map> response = patch(adminStepPath(workflow, 0), loginAs(admin), "en", Map.of("type", "echo"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody()).doesNotContainKey("code");
        assertThat(storedStep(workflow, 0)).containsEntry("type", "drive.read");
    }

    @Test
    void aPinnedAppendNamingNoRunnableModelIsRefusedAtItsStep() {
        UserView owner = member(newUser("lock-pin"));
        WorkflowView workflow = workflowService.createDraft(owner.id(), "Pinned " + UUID.randomUUID());

        ResponseEntity<Map> response = send(HttpMethod.POST, "/api/v1/workflows/" + workflow.id() + "/steps",
                loginAs(owner), "vi", Map.of("type", "generate_video", "config", Map.of("model", "nope")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((String) errors(response).get("steps[0].config"))
                .matches("model: (NO_RUNNABLE_MODELS|MODEL_NOT_RUNNABLE).*");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workflow_step WHERE workflow_id = ?", Integer.class,
                workflow.id())).isZero();
    }
}
