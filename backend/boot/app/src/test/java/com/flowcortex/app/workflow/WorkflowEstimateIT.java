package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewStep;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.WorkflowView;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * {@code GET /api/v1/workflows/{id}/estimate} against the real app with credits on, at the seeded prices:
 * the per-step credits a member is served, equal to the workflow read's total where that read prices the same steps.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.credits.enabled=true",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
class WorkflowEstimateIT extends AbstractWorkflowHttpIT {

    private static final String TRANSLATE_THREE = "{\"child\":{\"type\":\"translate\"},\"maxItems\":3}";

    record StepView(UUID stepId, int stepOrder, String type, long credits) {
    }

    record EstimateView(long totalCredits, List<StepView> steps) {
    }

    record PricedWorkflowView(UUID id, Long estimatedCredits) {
    }

    record VisibilityView(String visibility) {
    }

    record ProblemView(int status, String detail) {
    }

    @Test
    void theOwnerReadsEachStepAtItsSeededPriceAndTheTotalEqualsTheWorkflowRead() {
        UserView owner = newUser("estimate-seeded");
        String token = loginAs(owner);
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("probe", "probe", null),
                new NewWorkflowStep("audio", "extract_audio", null),
                new NewWorkflowStep("gate", "APPROVAL_CHECKPOINT", null),
                new NewWorkflowStep("render", "render_video", null, "{\"profile\":\"vertical_ad_v1\"}"));

        ResponseEntity<EstimateView> response = get(estimatePath(workflow.id()), token, EstimateView.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        EstimateView estimate = response.getBody();
        assertThat(estimate.steps()).extracting(StepView::credits).containsExactly(10L, 50L, 0L, 200L);
        assertThat(estimate.steps()).extracting(StepView::stepOrder).containsExactly(1, 2, 3, 4);
        assertThat(estimate.steps()).extracting(StepView::type)
                .containsExactly("probe", "extract_audio", "APPROVAL_CHECKPOINT", "render_video");
        assertThat(estimate.steps()).extracting(StepView::stepId)
                .containsExactlyElementsOf(workflow.steps().stream().map(step -> step.id()).toList());
        assertThat(estimate.totalCredits()).isEqualTo(260);
        assertThat(workflowRead(workflow.id(), token).estimatedCredits()).isEqualTo(260);
    }

    @Test
    void anIterateStepCostsItsOwnPricePlusMaxItemsTimesItsChild() {
        UserView owner = newUser("estimate-iterate");
        String token = loginAs(owner);
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("say", "echo", null),
                new NewWorkflowStep("each", "iterate", null, TRANSLATE_THREE));

        EstimateView estimate = get(estimatePath(workflow.id()), token, EstimateView.class).getBody();

        assertThat(estimate.steps()).extracting(StepView::credits).containsExactly(1L, 300L);
        assertThat(estimate.totalCredits()).isEqualTo(301);
        assertThat(workflowRead(workflow.id(), token).estimatedCredits()).isEqualTo(301);
    }

    @Test
    void aMemberSharedWithReadsTheIterateStepAtItsFullPriceThoughItsConfigIsHidden() {
        UserView owner = newUser("estimate-shared-owner");
        UserView member = newUser("estimate-shared-member");
        WorkflowView workflow = newWorkflow(owner.id(), true, new NewWorkflowStep("each", "iterate", null,
                TRANSLATE_THREE));

        EstimateView estimate = get(estimatePath(workflow.id()), loginAs(member), EstimateView.class).getBody();

        assertThat(estimate.steps()).extracting(StepView::credits).containsExactly(300L);
        assertThat(estimate.totalCredits()).isEqualTo(300);
    }

    @Test
    void aMemberSharedWithIsServedThePublishedVersionNotTheDraft() {
        UserView owner = newUser("estimate-published-owner");
        UserView member = newUser("estimate-published-member");
        String ownerToken = loginAs(owner);
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("probe", "probe", null));
        ResponseEntity<VisibilityView> published = restTemplate.exchange("/api/v1/workflows/" + workflow.id() + "/visibility",
                HttpMethod.PATCH, jsonEntity(ownerToken, Map.of("visibility", "public")), VisibilityView.class);
        assertThat(published.getStatusCode()).isEqualTo(HttpStatus.OK);
        workflowService.addStep(owner.id(), workflow.id(), new NewStep("video", "generate_video", null, null));

        EstimateView memberEstimate = get(estimatePath(workflow.id()), loginAs(member), EstimateView.class).getBody();
        EstimateView ownerEstimate = get(estimatePath(workflow.id()), ownerToken, EstimateView.class).getBody();

        assertThat(memberEstimate.steps()).extracting(StepView::type).containsExactly("probe");
        assertThat(memberEstimate.totalCredits()).isEqualTo(10);
        assertThat(ownerEstimate.steps()).extracting(StepView::type).containsExactly("probe", "generate_video");
        assertThat(ownerEstimate.totalCredits()).isEqualTo(210);
    }

    @Test
    void anotherMembersPrivateWorkflowIsNotFound() {
        UserView owner = newUser("estimate-private-owner");
        UserView other = newUser("estimate-private-other");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("say", "echo", null));

        ResponseEntity<ProblemView> response = get(estimatePath(workflow.id()), loginAs(other), ProblemView.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void anUnknownWorkflowIsNotFound() {
        String token = loginAs(newUser("estimate-unknown"));

        ResponseEntity<ProblemView> response = get(estimatePath(UUID.randomUUID()), token, ProblemView.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void withoutATokenTheAnswerIs401() {
        UserView owner = newUser("estimate-anonymous");
        WorkflowView workflow = newWorkflow(owner.id(), false, new NewWorkflowStep("say", "echo", null));

        ResponseEntity<ProblemView> response = get(estimatePath(workflow.id()), null, ProblemView.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private PricedWorkflowView workflowRead(UUID workflowId, String token) {
        return get("/api/v1/workflows/" + workflowId, token, PricedWorkflowView.class).getBody();
    }

    private static String estimatePath(UUID workflowId) {
        return "/api/v1/workflows/" + workflowId + "/estimate";
    }

    private static HttpEntity<Object> jsonEntity(String token, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(body, headers);
    }
}
