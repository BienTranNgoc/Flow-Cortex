package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.TextCall;
import com.flowcortex.credit.api.TextModel;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.llm.api.ModelResolution;
import com.flowcortex.llm.api.ModelResolveRequest;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import com.flowcortex.workflow.domain.WorkflowStep;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** {@link EstimateBreakdown}: the per-step credits of a served definition, pure over steps, pins and prices. */
class EstimateBreakdownTest {

    private static final UUID WORKFLOW_ID = UUID.randomUUID();
    private static final String TRANSLATE_THREE = "{\"child\":{\"type\":\"translate\"},\"maxItems\":3}";

    private final CreditAccounts credits = mock(CreditAccounts.class);
    private final ModelCatalog catalog = mock(ModelCatalog.class);
    private final StepExecutorRegistry registry = new StepExecutorRegistry(mock(MediaJobs.class), Clock.systemUTC());
    private final StepPricer pricer = new StepPricer(credits, registry, catalog, LlmTextProperties.DEFAULTS);
    /** The distinct types each price read was asked for. */
    private final List<Collection<String>> priceReads = new ArrayList<>();

    private static WorkflowStep step(int order, String type) {
        return step(order, type, null);
    }

    private static WorkflowStep step(int order, String type, String config) {
        return new WorkflowStep(UUID.randomUUID(), WORKFLOW_ID, (short) order, "step" + order, type, null, config);
    }

    private WorkflowEstimateView estimate(List<WorkflowStep> steps, Map<String, Long> prices) {
        return EstimateBreakdown.of(steps.stream().map(EstimateBreakdown.Item::of).toList(), pricer, types -> {
            priceReads.add(List.copyOf(types));
            return prices.entrySet().stream().filter(entry -> types.contains(entry.getKey()))
                    .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        });
    }

    private static List<Long> credits(WorkflowEstimateView view) {
        return view.steps().stream().map(WorkflowEstimateView.Line::credits).toList();
    }

    @Test
    void eachStepIsPricedAtItsTypeInStepOrderAndTheTotalIsTheirSum() {
        List<WorkflowStep> steps = List.of(step(1, "probe"), step(2, "extract_audio"),
                step(3, "APPROVAL_CHECKPOINT"), step(4, "render_video"));

        WorkflowEstimateView view = estimate(steps,
                Map.of("probe", 10L, "extract_audio", 50L, "APPROVAL_CHECKPOINT", 0L, "render_video", 200L));

        assertThat(credits(view)).containsExactly(10L, 50L, 0L, 200L);
        assertThat(view.steps()).extracting(WorkflowEstimateView.Line::stepOrder).containsExactly(1, 2, 3, 4);
        assertThat(view.steps()).extracting(WorkflowEstimateView.Line::type)
                .containsExactly("probe", "extract_audio", "APPROVAL_CHECKPOINT", "render_video");
        assertThat(view.steps()).extracting(WorkflowEstimateView.Line::stepId)
                .containsExactlyElementsOf(steps.stream().map(WorkflowStep::getId).toList());
        assertThat(view.totalCredits()).isEqualTo(260);
        assertThat(view.complete()).isTrue();
    }

    @Test
    void anIterateStepCostsItsOwnPricePlusMaxItemsTimesItsChild() {
        List<WorkflowStep> steps = List.of(step(1, "echo"), step(2, "iterate", TRANSLATE_THREE));

        WorkflowEstimateView view = estimate(steps, Map.of("echo", 1L, "iterate", 0L, "translate", 100L));

        assertThat(credits(view)).containsExactly(1L, 300L);
        assertThat(view.totalCredits()).isEqualTo(301);
    }

    @Test
    void anIterateStepWithAnUnreadableConfigIsPricedAsItsOwnTypeAlone() {
        WorkflowEstimateView view = estimate(List.of(step(1, "iterate", "{}")), Map.of("iterate", 7L));

        assertThat(credits(view)).containsExactly(7L);
        assertThat(view.totalCredits()).isEqualTo(7);
    }

    @Test
    void aRepeatedTypeIsPricedOnEachStepAndReadOnce() {
        List<WorkflowStep> steps = List.of(step(1, "probe"), step(2, "probe"), step(3, "probe"), step(4, "echo"));

        WorkflowEstimateView view = estimate(steps, Map.of("probe", 10L, "echo", 1L));

        assertThat(credits(view)).containsExactly(10L, 10L, 10L, 1L);
        assertThat(view.totalCredits()).isEqualTo(31);
        assertThat(priceReads).singleElement().asList().containsExactly("probe", "echo");
    }

    @Test
    void theIterateStepAndItsChildAreReadOnceEach() {
        List<WorkflowStep> steps = List.of(step(1, "echo"), step(2, "iterate", TRANSLATE_THREE),
                step(3, "translate"));

        estimate(steps, Map.of("echo", 1L, "iterate", 0L, "translate", 100L));

        assertThat(priceReads).singleElement().asList().containsExactly("echo", "iterate", "translate");
    }

    @Test
    void aWorkflowWithNoStepsIsFreeHasNoLinesAndReadsNoPrice() {
        WorkflowEstimateView view = estimate(List.of(), Map.of());

        assertThat(view.steps()).isEmpty();
        assertThat(view.totalCredits()).isZero();
        assertThat(view.complete()).isTrue();
        assertThat(priceReads).isEmpty();
    }

    @Test
    void aTypeMissingFromThePricesLeavesItsStepUnpricedAndTheEstimateIncomplete() {
        List<WorkflowStep> steps = List.of(step(1, "probe"), step(2, "render_video"), step(3, "echo"));

        WorkflowEstimateView view = estimate(steps, Map.of("probe", 10L, "echo", 1L));

        assertThat(credits(view)).containsExactly(10L, null, 1L);
        assertThat(view.totalCredits()).isEqualTo(11);
        assertThat(view.complete()).isFalse();
    }

    @Test
    void aModelPinPricesTheStepAtThatModelNotAtTheDefault() {
        when(catalog.resolve(new ModelResolveRequest("llm.text", null, null, "gemini-3.8-flash", true)))
                .thenReturn(new ModelResolution.Resolved("llm.text", "gemini-3.8-flash", "gemini", "text"));
        when(catalog.resolve(new ModelResolveRequest("llm.text", "gemini-pro", null, "gemini-3.8-flash", true)))
                .thenReturn(new ModelResolution.Resolved("llm.text", "gemini-pro", "gemini", "text"));
        when(credits.estimateLines(TextCall.lines(new TextModel("gemini", "gemini-3.8-flash"), 1000L, 500L)))
                .thenReturn(6L);
        when(credits.estimateLines(TextCall.lines(new TextModel("gemini", "gemini-pro"), 1000L, 500L)))
                .thenReturn(100L);

        WorkflowEstimateView view = estimate(List.of(step(1, "llm.text", "{}"),
                step(2, "llm.text", "{\"model\":\"gemini-pro\"}")), Map.of());

        assertThat(credits(view)).containsExactly(6L, 100L);
        assertThat(view.totalCredits()).isEqualTo(106);
        assertThat(view.complete()).isTrue();
    }

    @Test
    void aPinnedModelWithoutAPriceIsAnUnpricedLineAndTheOthersStillAdd() {
        when(catalog.resolve(any(ModelResolveRequest.class))).thenReturn(
                new ModelResolution.Resolved("llm.text", "gemini-experimental", "gemini", "text"));
        when(credits.estimateLines(any())).thenThrow(new IllegalStateException("no rate card"));

        WorkflowEstimateView view = estimate(List.of(step(1, "probe"),
                step(2, "llm.text", "{\"model\":\"gemini-experimental\"}"), step(3, "echo")),
                Map.of("probe", 10L, "echo", 12L));

        assertThat(credits(view)).containsExactly(10L, null, 12L);
        assertThat(view.totalCredits()).isEqualTo(22);
        assertThat(view.complete()).isFalse();
    }
}
