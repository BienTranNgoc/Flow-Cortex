package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.UpdateWorkflow;
import com.flowcortex.workflow.api.WorkflowView;
import java.util.List;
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
import org.testcontainers.junit.jupiter.Testcontainers;

/** {@code GET /api/v1/workflows/{id}/readiness} against the real, fully-wired app. */
@Testcontainers
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class WorkflowReadinessIT extends AbstractWorkflowHttpIT {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    record FaultView(int stepOrder, UUID stepId, String kind, String message) {
    }

    record ReadinessView(boolean ready, List<FaultView> faults, List<String> unavailableTypes) {
    }

    @Test
    void theOwnerReadsAnEmptyDraftAsNotReadyWithOneFaultForTheWholeWorkflow() {
        UserView owner = newUser("http-ready-owner");
        UUID id = newWorkflow(owner.id(), false).id();

        ResponseEntity<ReadinessView> response = get(path(id), loginAs(owner), ReadinessView.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().ready()).isFalse();
        assertThat(response.getBody().faults()).singleElement().satisfies(fault -> {
            assertThat(fault.stepOrder()).isZero();
            assertThat(fault.stepId()).isNull();
            assertThat(fault.kind()).isEqualTo("INCOMPLETE");
        });
    }

    @Test
    void anotherMemberOfAPublishedPublicWorkflowGets403AndNoStepContent() {
        UserView owner = newUser("http-ready-pub-owner");
        UserView other = newUser("http-ready-pub-other");
        WorkflowView shared = newWorkflow(owner.id(), true, new NewWorkflowStep("secret-name", "echo", null));

        ResponseEntity<String> response = get(path(shared.id()), loginAs(other), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody()).doesNotContain("secret-name");
    }

    @Test
    void anotherMemberOfAPrivateDraftGets404LikeAnUnknownId() {
        UserView owner = newUser("http-ready-priv-owner");
        UserView other = newUser("http-ready-priv-other");
        UUID id = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null)).id();
        String token = loginAs(other);

        assertThat(get(path(id), token, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get(path(UUID.randomUUID()), token, String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void anAnonymousCallerGets401() {
        UserView owner = newUser("http-ready-anon-owner");
        UUID id = newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null)).id();

        assertThat(get(path(id), null, String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void theOwnerOfAPublishedWorkflowSeesTheDraftsFaultNotTheVersionPointers() {
        UserView owner = newUser("http-ready-draft-owner");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("one", "echo", null),
                new NewWorkflowStep("two", "echo", null));
        workflowService.updateWorkflow(owner.id(), workflow.id(), new UpdateWorkflow(null, "published"));
        // The saved version holds two runnable steps; only the live draft is broken.
        jdbcTemplate.update("UPDATE workflow_step SET input_ref = '{step:2}' WHERE workflow_id = ? AND step_order = 1",
                workflow.id());

        ReadinessView readiness = get(path(workflow.id()), loginAs(owner), ReadinessView.class).getBody();

        assertThat(readiness.ready()).isFalse();
        assertThat(readiness.faults()).singleElement().satisfies(fault -> {
            assertThat(fault.stepOrder()).isEqualTo(1);
            assertThat(fault.kind()).isEqualTo("INCOMPLETE");
        });
    }

    @Test
    void aVietnameseCallerReadsTheFaultTextInVietnamese() {
        UserView owner = newUser("http-ready-vi-owner");
        UUID id = newWorkflow(owner.id(), false).id();
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(loginAs(owner));
        headers.set(HttpHeaders.ACCEPT_LANGUAGE, "vi");

        ResponseEntity<ReadinessView> response = restTemplate.exchange(path(id), HttpMethod.GET,
                new HttpEntity<>(headers), ReadinessView.class);

        assertThat(response.getBody().faults()).singleElement()
                .satisfies(fault -> assertThat(fault.message()).isNotBlank().matches(".*[À-ỹ].*"));
    }

    private static String path(UUID workflowId) {
        return "/api/v1/workflows/" + workflowId + "/readiness";
    }
}
