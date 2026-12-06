package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.ProductVideoWorkflow;
import java.sql.Timestamp;
import java.time.Instant;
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

/** {@code POST /api/v1/workflows/{id}/fork}: the success answer and every refusal the member UI maps. */
@SuppressWarnings({"unchecked", "rawtypes"})
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class WorkflowForkEndpointsIT extends AbstractWorkflowHttpIT {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void aMemberForksAWorkflowTheOwnerOpenedForForking() {
        UserView ana = newUser("fk-ok-ana");
        UserView ben = member(ana, "fk-ok-ben");
        UUID source = insertWorkflow(ana.id(), true, "Ana flow");

        ResponseEntity<Map> forked = fork(source, loginAs(ben), null);

        assertThat(forked.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(forked.getBody()).containsEntry("forkedFromId", source.toString())
                .containsEntry("owned", true).containsEntry("visibility", "private")
                .containsEntry("status", "draft").containsEntry("bookmarked", false);
    }

    @Test
    void theOwnerCannotForkTheirOwnWorkflow() {
        UserView ana = newUser("fk-own-ana");
        UUID source = insertWorkflow(ana.id(), true, "Mine");

        ResponseEntity<Map> refused = fork(source, loginAs(ana), null);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(refused.getBody()).containsEntry("code", "CANNOT_FORK_OWN");
    }

    @Test
    void aWorkflowTheOwnerDidNotOpenIs403() {
        UserView ana = newUser("fk-closed-ana");
        UserView ben = member(ana, "fk-closed-ben");
        UUID source = insertWorkflow(ana.id(), false, "Closed");

        ResponseEntity<Map> refused = fork(source, loginAs(ben), null);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(String.valueOf(refused.getBody().get("detail")))
                .isEqualTo("The owner has not allowed this workflow to be copied");
        assertThat(refused.getBody()).doesNotContainKey("code");
    }

    @Test
    void theFixedProductVideoWorkflowIs409() {
        UserView ana = newUser("fk-fixed-ana");

        ResponseEntity<Map> refused = fork(ProductVideoWorkflow.ID, loginAs(ana), null);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(String.valueOf(refused.getBody().get("detail")))
                .isEqualTo("This built-in workflow cannot be copied or exported");
    }

    @Test
    void aWorkflowWithAConnectorStepIsRefused() {
        UserView ana = newUser("fk-connector-ana");
        UserView ben = member(ana, "fk-connector-ben");
        UUID source = insertWorkflow(ana.id(), true, "Calls a service");
        insertStep(source, 2, "connector.call", null);

        ResponseEntity<Map> refused = fork(source, loginAs(ben), null);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(refused.getBody()).containsEntry("code", "CANNOT_FORK_CONNECTOR_STEP");
        assertThat(copiesOf(source)).isZero();
    }

    @Test
    void aCallStepNamingAWorkflowTheForkerCannotSeeIsRefusedWithTheStepField() {
        UserView ana = newUser("fk-call-ana");
        UserView ben = member(ana, "fk-call-ben");
        UUID hidden = insertWorkflow(ana.id(), false, "Private child");
        jdbc.update("UPDATE workflow SET visibility = 'private', status = 'draft' WHERE id = ?", hidden);
        UUID source = insertWorkflow(ana.id(), true, "Parent");
        insertStep(source, 2, "workflow.call", "{\"workflowId\":\"" + hidden + "\"}");

        ResponseEntity<Map> refused = fork(source, loginAs(ben), null);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(refused.getBody()).containsEntry("code", "FORK_REFERENCE_UNRESOLVED");
        assertThat((Map<String, Object>) refused.getBody().get("errors")).containsOnlyKeys("step2.config");
        assertThat(copiesOf(source)).isZero();
    }

    @Test
    void aWorkflowTheMemberCannotSeeIs404() {
        UserView ana = newUser("fk-hidden-ana");
        UserView ben = member(ana, "fk-hidden-ben");
        UUID source = insertWorkflow(ana.id(), false, "Private draft");
        jdbc.update("UPDATE workflow SET allow_fork = true, visibility = 'private' WHERE id = ?", source);

        ResponseEntity<Map> refused = fork(source, loginAs(ben), null);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(copiesOf(source)).isZero();
    }

    @Test
    void aRefusalIsAnsweredInTheCallersLanguage() {
        UserView ana = newUser("fk-vi-ana");
        UserView ben = member(ana, "fk-vi-ben");
        UUID source = insertWorkflow(ana.id(), false, "Closed");

        ResponseEntity<Map> refused = fork(source, loginAs(ben), "vi");

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(String.valueOf(refused.getBody().get("detail")))
                .isEqualTo("Chủ sở hữu chưa cho phép sao chép quy trình này");
    }

    private ResponseEntity<Map> fork(UUID workflowId, String token, String language) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        if (language != null) {
            headers.set(HttpHeaders.ACCEPT_LANGUAGE, language);
        }
        return restTemplate.exchange("/api/v1/workflows/" + workflowId + "/fork", HttpMethod.POST,
                new HttpEntity<>(null, headers), Map.class);
    }

    private int copiesOf(UUID source) {
        return jdbc.queryForObject("SELECT count(*) FROM workflow WHERE forked_from_id = ?", Integer.class, source);
    }

    private UserView member(UserView creator, String prefix) {
        return userService.createUser(creator.id(), uniqueEmail(prefix), "password123", "Member", "MEMBER");
    }

    /** A published workflow with one echo step, public and open for forking when {@code openForForking}. */
    private UUID insertWorkflow(UUID ownerId, boolean openForForking, String name) {
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO workflow (id, owner_id, name, is_shared, visibility, created_at, updated_at, status,"
                + " allow_fork) VALUES (?, ?, ?, true, 'public', ?, ?, 'published', ?)", id, ownerId, name, now, now,
                openForForking);
        insertStep(id, 1, "echo", null);
        return id;
    }

    private void insertStep(UUID workflowId, int order, String type, String config) {
        jdbc.update("INSERT INTO workflow_step (id, workflow_id, step_order, name, type, config) "
                + "VALUES (?, ?, ?, 'Step', ?, ?::jsonb)", UUID.randomUUID(), workflowId, order, type, config);
    }
}
