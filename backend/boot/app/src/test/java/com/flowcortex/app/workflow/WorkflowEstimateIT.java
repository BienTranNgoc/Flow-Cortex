package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.catalog.ModelCatalogService;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewStep;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.WorkflowView;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
 * {@code GET /api/v1/workflows/{id}/estimate} against the real app with credits on, at the seeded prices:
 * the per-step credits a member is served, equal to the workflow read's total where that read prices the same steps.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.credits.enabled=true",
        "flowcortex.llm.gemini.api-key=it-key",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
class WorkflowEstimateIT extends AbstractWorkflowHttpIT {

    private static final String TRANSLATE_THREE = "{\"child\":{\"type\":\"translate\"},\"maxItems\":3}";

    private static final String DEFAULT_MODEL = "gemini-3.8-flash";
    private static final String LITE_MODEL = "gemini-3.5-flash-lite";
    private static final String PREMIUM_MODEL = "gemini-3.8-pro-estimate-it";
    private static final String UNPRICED_MODEL = "gemini-unpriced-estimate-it";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ModelCatalogService catalog;

    record StepView(UUID stepId, int stepOrder, String type, Long credits) {
    }

    record EstimateView(long totalCredits, boolean complete, List<StepView> steps) {
    }

    record StartRequest(String input) {
    }

    record RefusalView(int status, String code, Long balance, Long required) {
    }

    @BeforeEach
    @AfterEach
    void removeExtraTextModels() {
        jdbcTemplate.update("DELETE FROM model_catalog WHERE capability = 'llm.text' AND model_key IN (?, ?)",
                PREMIUM_MODEL, UNPRICED_MODEL);
        jdbcTemplate.update("DELETE FROM rate_card WHERE rate_card_ref = 'text' AND model_key IN (?, ?)",
                PREMIUM_MODEL, UNPRICED_MODEL);
    }

    private void seedTextModel(String modelKey, String tier, Integer inPerMillion, Integer outPerMillion) {
        jdbcTemplate.update("INSERT INTO model_catalog (capability, model_key, provider_key, vendor_label, "
                + "maker_label, mode, enabled, not_implemented, tier) "
                + "VALUES ('llm.text', ?, 'gemini', 'Google', 'Google', 'text', true, false, ?) "
                + "ON CONFLICT (capability, model_key) DO UPDATE SET enabled = true, not_implemented = false, "
                + "mode = 'text', tier = EXCLUDED.tier", modelKey, tier);
        if (inPerMillion != null) {
            for (Object[] row : new Object[][] {{"per_1m_tokens_in", inPerMillion},
                    {"per_1m_tokens_out", outPerMillion}}) {
                jdbcTemplate.update("INSERT INTO rate_card (id, rate_card_ref, pricing_unit, provider_key, "
                        + "model_key, credits_per_unit, markup_pct, effective_from) VALUES (?, 'text', ?, 'gemini', "
                        + "?, ?, 0, TIMESTAMPTZ '2026-10-18 00:00:00+00')", UUID.randomUUID(), row[0], modelKey,
                        row[1]);
            }
        }
        catalog.switchCapability("llm.text", true);
    }

    private UserView memberWithBalance(String prefix, long balance) throws InterruptedException {
        UserView member = newUser(prefix);
        for (int attempt = 0; attempt < 200 && jdbcTemplate.queryForObject(
                "SELECT count(*) FROM credit_wallet WHERE user_id = ?", Long.class, member.id()) != 1; attempt++) {
            Thread.sleep(50);
        }
        jdbcTemplate.update("UPDATE credit_wallet SET balance = ? WHERE user_id = ?", balance, member.id());
        return member;
    }

    @Test
    void aModelPinPricesTheStepAtThatModelAndATierPinAtItsResolvedModel() {
        seedTextModel(PREMIUM_MODEL, "premium", 50_000, 100_000);
        UserView owner = newUser("estimate-pins");
        String token = loginAs(owner);
        WorkflowView workflow = newWorkflow(owner.id(), false,
                new NewWorkflowStep("plain", "llm.text", null, "{\"prompt\":\"a\"}"),
                new NewWorkflowStep("tiered", "llm.text", null, "{\"prompt\":\"a\",\"tier\":\"cheap\"}"),
                new NewWorkflowStep("pinned", "llm.text", null,
                        "{\"prompt\":\"a\",\"model\":\"" + PREMIUM_MODEL + "\"}"),
                new NewWorkflowStep("lite", "llm.text", null,
                        "{\"prompt\":\"a\",\"model\":\"" + LITE_MODEL + "\"}"),
                new NewWorkflowStep("standard", "llm.text", null, "{\"prompt\":\"a\",\"tier\":\"standard\"}"));

        EstimateView estimate = get(estimatePath(workflow.id()), token, EstimateView.class).getBody();

        List<Long> lines = estimate.steps().stream().map(StepView::credits).toList();
        assertThat(lines.get(2)).isEqualTo(100L);
        assertThat(lines.get(0)).isLessThan(lines.get(2)).isNotNull();
        assertThat(lines.get(1)).isEqualTo(lines.get(3));
        // The seed has a cheap and a standard model with different rates: the tier pin must move the price.
        assertThat(lines.get(1)).isLessThan(lines.get(4));
        assertThat(lines.get(4)).isEqualTo(lines.get(0));
        assertThat(estimate.complete()).isTrue();
        assertThat(estimate.totalCredits()).isEqualTo(lines.stream().mapToLong(Long::longValue).sum());
    }

    @Test
    void anImageStepIsPricedAtItsPinnedModel() {
        UserView owner = newUser("estimate-image");
        String token = loginAs(owner);
        WorkflowView workflow = newWorkflow(owner.id(), false,
                new NewWorkflowStep("cheap", "image.gen", null, "{\"model\":\"imagen-4\",\"prompt\":\"a cat\"}"),
                new NewWorkflowStep("dear", "image.gen", null,
                        "{\"model\":\"ideogram-v3-turbo\",\"prompt\":\"a cat\"}"));

        EstimateView estimate = get(estimatePath(workflow.id()), token, EstimateView.class).getBody();

        assertThat(estimate.steps()).extracting(StepView::credits).containsExactly(20L, 30L);
        assertThat(estimate.totalCredits()).isEqualTo(50);
        assertThat(estimate.complete()).isTrue();
    }

    @Test
    void aPinnedModelWithoutAPriceIsAnUnpricedLineNotAnError() {
        seedTextModel(UNPRICED_MODEL, "premium", null, null);
        UserView owner = newUser("estimate-unpriced");
        String token = loginAs(owner);
        WorkflowView workflow = newWorkflow(owner.id(), false,
                new NewWorkflowStep("probe", "probe", null),
                new NewWorkflowStep("pinned", "llm.text", null,
                        "{\"prompt\":\"a\",\"model\":\"" + UNPRICED_MODEL + "\"}"),
                new NewWorkflowStep("audio", "extract_audio", null));

        ResponseEntity<EstimateView> response = get(estimatePath(workflow.id()), token, EstimateView.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        EstimateView estimate = response.getBody();
        assertThat(estimate.steps()).extracting(StepView::credits).containsExactly(10L, null, 50L);
        assertThat(estimate.totalCredits()).isEqualTo(60);
        assertThat(estimate.complete()).isFalse();
    }

    @Test
    void theEstimateTotalIsTheAmountTheRunStartRequires() throws InterruptedException {
        seedTextModel(PREMIUM_MODEL, "premium", 50_000, 100_000);
        UserView member = memberWithBalance("estimate-start", 1);
        String token = loginAs(member);
        WorkflowView workflow = newWorkflow(member.id(), false,
                new NewWorkflowStep("plain", "llm.text", null, "{\"prompt\":\"a\"}"),
                new NewWorkflowStep("pinned", "llm.text", null,
                        "{\"prompt\":\"a\",\"model\":\"" + PREMIUM_MODEL + "\"}"),
                new NewWorkflowStep("say", "echo", null),
                new NewWorkflowStep("image", "image.gen", null, "{\"model\":\"imagen-4\",\"prompt\":\"a cat\"}"));
        EstimateView estimate = get(estimatePath(workflow.id()), token, EstimateView.class).getBody();
        assertThat(estimate.complete()).isTrue();
        assertThat(estimate.steps()).extracting(StepView::credits).contains(20L);
        jdbcTemplate.update("UPDATE credit_wallet SET balance = ? WHERE user_id = ?", estimate.totalCredits() - 1,
                member.id());

        ResponseEntity<RefusalView> refused = post("/api/v1/workflows/" + workflow.id() + "/runs", token,
                new StartRequest("input"), RefusalView.class);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
        assertThat(refused.getBody().code()).isEqualTo("INSUFFICIENT_CREDITS");
        assertThat(refused.getBody().required()).isEqualTo(estimate.totalCredits());
    }

    @Test
    void theWorkflowReadCostFollowsAPinChangeAndEqualsTheEstimateTotal() {
        seedTextModel(PREMIUM_MODEL, "premium", 50_000, 100_000);
        UserView owner = newUser("estimate-read");
        String token = loginAs(owner);
        WorkflowView workflow = newWorkflow(owner.id(), false,
                new NewWorkflowStep("ask", "llm.text", null,
                        "{\"prompt\":\"a\",\"model\":\"" + PREMIUM_MODEL + "\"}"));

        EstimateView estimate = get(estimatePath(workflow.id()), token, EstimateView.class).getBody();

        assertThat(estimate.totalCredits()).isEqualTo(100);
        assertThat(workflowRead(workflow.id(), token).estimatedCredits()).isEqualTo(100L);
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
    void aMemberSharedWithReadsTheSameCostAsTheEstimateForAPinnedStepWhoseConfigIsHidden() {
        seedTextModel(PREMIUM_MODEL, "premium", 50_000, 100_000);
        UserView owner = newUser("estimate-hidden-owner");
        UserView member = newUser("estimate-hidden-member");
        WorkflowView workflow = newWorkflow(owner.id(), true,
                new NewWorkflowStep("pinned", "llm.text", null,
                        "{\"prompt\":\"a\",\"model\":\"" + PREMIUM_MODEL + "\"}"),
                new NewWorkflowStep("image", "image.gen", null, "{\"model\":\"imagen-4\",\"prompt\":\"a cat\"}"));
        String token = loginAs(member);

        EstimateView estimate = get(estimatePath(workflow.id()), token, EstimateView.class).getBody();

        assertThat(estimate.totalCredits()).isEqualTo(120);
        assertThat(workflowRead(workflow.id(), token).estimatedCredits()).isEqualTo(estimate.totalCredits());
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
