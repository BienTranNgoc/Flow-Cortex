package com.flowcortex.app.drive;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.app.workflow.AbstractWorkflowHttpIT;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowView;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/** The retired Drive item, upload and suggestion routes are gone; the Memory routes beside them still answer. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "flowcortex.spaces.enabled=true")
@AutoConfigureTestRestTemplate
class DriveRetiredRoutesIT extends AbstractWorkflowHttpIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final String ITEMS = "/api/v1/drive/items";
    private static final String MEMORY = "/api/v1/drive/memory";

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void everyRetiredRouteIsNotFoundAndStoresNothing() {
        UserView user = newUser("drive-retired");
        String token = loginAs(user);
        String item = ITEMS + "/" + UUID.randomUUID();
        Map<String, Object> text = Map.of("name", "Bio", "contentType", "text", "semanticRole", "company_bio",
                "textValue", "text");

        assertNotFound(HttpMethod.GET, ITEMS, token, null);
        assertNotFound(HttpMethod.POST, ITEMS, token, text);
        assertNotFound(HttpMethod.GET, item, token, null);
        assertNotFound(HttpMethod.PATCH, item, token, Map.of("name", "x"));
        assertNotFound(HttpMethod.DELETE, item, token, null);
        assertNotFound(HttpMethod.POST, "/api/v1/drive/uploads", token, Map.of("fileName", "a.png", "size", 3));
        assertNotFound(HttpMethod.GET, "/api/v1/drive/suggestions", token, null);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM drive_item WHERE owner_id = ?", Long.class, user.id()))
                .isZero();
    }

    @Test
    void memoryListTextPinAndHideStillAnswer() {
        UserView owner = newUser("drive-memory-kept");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null));
        RunView run = workflowRunService.startRun(owner.id(), workflow.id(), "still here");
        awaitTerminal(owner.id(), run.id());
        UUID entry = awaitEntry(run.id());
        String token = loginAs(owner);
        String path = MEMORY + "/" + entry;

        assertThat(status(HttpMethod.GET, MEMORY, token, null)).isEqualTo(HttpStatus.OK);
        assertThat(status(HttpMethod.GET, path + "/text", token, null)).isEqualTo(HttpStatus.OK);
        assertThat(status(HttpMethod.POST, path + "/pin", token, null)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(status(HttpMethod.DELETE, path + "/pin", token, null)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(status(HttpMethod.POST, path + "/hide", token, null)).isEqualTo(HttpStatus.NO_CONTENT);
    }

    private void assertNotFound(HttpMethod method, String path, String token, Object body) {
        assertThat(status(method, path, token, body)).as("%s %s", method, path).isEqualTo(HttpStatus.NOT_FOUND);
    }

    private HttpStatus status(HttpMethod method, String path, String token, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        ResponseEntity<String> response = restTemplate.exchange(path, method, new HttpEntity<>(body, headers),
                String.class);
        return HttpStatus.valueOf(response.getStatusCode().value());
    }

    private UUID awaitEntry(UUID runId) {
        Instant deadline = Instant.now().plus(TIMEOUT);
        while (true) {
            List<UUID> entries = jdbc.queryForList("SELECT id FROM memory_result WHERE run_id = ?", UUID.class,
                    runId);
            if (!entries.isEmpty()) {
                return entries.get(0);
            }
            assertThat(Instant.now()).as("memory entry within %s", TIMEOUT).isBefore(deadline);
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while waiting", e);
            }
        }
    }
}
