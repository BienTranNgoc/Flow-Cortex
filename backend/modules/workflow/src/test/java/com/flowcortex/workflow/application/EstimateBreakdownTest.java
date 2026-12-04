package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.workflow.api.WorkflowEstimateView;
import com.flowcortex.workflow.domain.WorkflowStep;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** {@link EstimateBreakdown}: the per-step credits of a served definition, pure over steps and prices. */
class EstimateBreakdownTest {

    private static final UUID WORKFLOW_ID = UUID.randomUUID();
    private static final String TRANSLATE_THREE = "{\"child\":{\"type\":\"translate\"},\"maxItems\":3}";

    private static WorkflowStep step(int order, String type) {
        return step(order, type, null);
    }

    private static WorkflowStep step(int order, String type, String config) {
        return new WorkflowStep(UUID.randomUUID(), WORKFLOW_ID, (short) order, "step" + order, type, null, config);
    }

    private static List<Long> credits(WorkflowEstimateView view) {
        return view.steps().stream().map(WorkflowEstimateView.Line::credits).toList();
    }

    @Test
    void eachStepIsPricedAtItsTypeInStepOrderAndTheTotalIsTheirSum() {
        List<WorkflowStep> steps = List.of(step(1, "probe"), step(2, "extract_audio"),
                step(3, "APPROVAL_CHECKPOINT"), step(4, "render_video"));

        WorkflowEstimateView view = EstimateBreakdown.of(steps,
                Map.of("probe", 10L, "extract_audio", 50L, "APPROVAL_CHECKPOINT", 0L, "render_video", 200L));

        assertThat(credits(view)).containsExactly(10L, 50L, 0L, 200L);
        assertThat(view.steps()).extracting(WorkflowEstimateView.Line::stepOrder).containsExactly(1, 2, 3, 4);
        assertThat(view.steps()).extracting(WorkflowEstimateView.Line::type)
                .containsExactly("probe", "extract_audio", "APPROVAL_CHECKPOINT", "render_video");
        assertThat(view.steps()).extracting(WorkflowEstimateView.Line::stepId)
                .containsExactlyElementsOf(steps.stream().map(WorkflowStep::getId).toList());
        assertThat(view.totalCredits()).isEqualTo(260);
    }

    @Test
    void anIterateStepCostsItsOwnPricePlusMaxItemsTimesItsChild() {
        List<WorkflowStep> steps = List.of(step(1, "echo"), step(2, "iterate", TRANSLATE_THREE));

        WorkflowEstimateView view = EstimateBreakdown.of(steps, Map.of("echo", 1L, "iterate", 0L, "translate", 100L));

        assertThat(credits(view)).containsExactly(1L, 300L);
        assertThat(view.totalCredits()).isEqualTo(301);
    }

    @Test
    void anIterateStepWithAnUnreadableConfigIsPricedAsItsOwnTypeAlone() {
        WorkflowEstimateView view = EstimateBreakdown.of(List.of(step(1, "iterate", "{}")), Map.of("iterate", 7L));

        assertThat(credits(view)).containsExactly(7L);
        assertThat(view.totalCredits()).isEqualTo(7);
    }

    @Test
    void aRepeatedTypeIsPricedOnEachStepAndReadOnce() {
        List<WorkflowStep> steps = List.of(step(1, "probe"), step(2, "probe"), step(3, "probe"), step(4, "echo"));

        WorkflowEstimateView view = EstimateBreakdown.of(steps, Map.of("probe", 10L, "echo", 1L));

        assertThat(credits(view)).containsExactly(10L, 10L, 10L, 1L);
        assertThat(view.totalCredits()).isEqualTo(31);
        assertThat(EstimateBreakdown.typesOf(steps)).containsExactly("probe", "echo");
    }

    @Test
    void typesOfIncludesTheIterateStepAndItsChildOnce() {
        List<WorkflowStep> steps = List.of(step(1, "echo"), step(2, "iterate", TRANSLATE_THREE),
                step(3, "translate"));

        assertThat(EstimateBreakdown.typesOf(steps)).containsExactly("echo", "iterate", "translate");
    }

    @Test
    void aWorkflowWithNoStepsIsFreeAndHasNoLines() {
        WorkflowEstimateView view = EstimateBreakdown.of(List.of(), Map.of());

        assertThat(view.steps()).isEmpty();
        assertThat(view.totalCredits()).isZero();
        assertThat(EstimateBreakdown.typesOf(List.of())).isEmpty();
    }

    @Test
    void aTypeMissingFromThePricesIsRefusedNamingIt() {
        List<WorkflowStep> steps = List.of(step(1, "probe"), step(2, "render_video"));

        assertThatThrownBy(() -> EstimateBreakdown.of(steps, Map.of("probe", 10L)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("render_video");
    }
}
