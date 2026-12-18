package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.TextCall;
import com.flowcortex.credit.api.TextModel;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.llm.api.ModelResolution;
import com.flowcortex.llm.api.ModelResolveRequest;
import com.flowcortex.workflow.api.RunStepChildView;
import com.flowcortex.workflow.api.RunStepCredits.StepCredits;
import com.flowcortex.workflow.api.RunStepView;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** {@link RunStepCreditsImpl}: what each step of a run was charged and what its stored config prices at. */
class RunStepCreditsImplTest {

    private final UUID runId = UUID.randomUUID();
    private final CreditAccounts credits = mock(CreditAccounts.class);
    private final ModelCatalog catalog = mock(ModelCatalog.class);
    private final RunStepRepository steps = mock(RunStepRepository.class);
    private final StepExecutorRegistry registry = new StepExecutorRegistry(List.of(new EchoStepExecutor()));
    private final RunStepCreditsImpl stepCredits = new RunStepCreditsImpl(credits, steps,
            new StepPricer(credits, registry, catalog, LlmTextProperties.DEFAULTS));

    private static RunStepView view(UUID id, int order, String type, List<RunStepChildView> children) {
        return new RunStepView(id, order, type, "completed", null, null, null, null, null, null, 1, null, 1, null,
                List.of(), "inline", children);
    }

    private static RunStepChildView child(UUID id, int index) {
        return new RunStepChildView(id, index, "completed", null, null, null, 1, null, null, List.of());
    }

    private RunView run(RunStepView... views) {
        return new RunView(runId, UUID.randomUUID(), UUID.randomUUID(), "running", "in", null, Instant.now(), null,
                List.of(views));
    }

    private RunStep row(UUID id, int order, String type, String config) {
        return new RunStep(id, runId, (short) order, type, null, config, null);
    }

    private RunStep childRow(UUID id, UUID parent) {
        RunStep child = mock(RunStep.class);
        when(child.getId()).thenReturn(id);
        when(child.getParentStepId()).thenReturn(parent);
        return child;
    }

    private void resolves(String pin, String modelKey, long price) {
        when(catalog.resolve(new ModelResolveRequest("llm.text", pin, null, "gemini-3.8-flash", true)))
                .thenReturn(new ModelResolution.Resolved("llm.text", modelKey, "gemini", "text"));
        when(credits.estimateLines(TextCall.lines(new TextModel("gemini", modelKey), 1000L, 500L)))
                .thenReturn(price);
    }

    @Test
    void isEmptyAndReadsNothingWhileCreditsAreOff() {
        when(credits.enabled()).thenReturn(false);

        assertThat(stepCredits.forRun(run(view(UUID.randomUUID(), 1, "echo", List.of())))).isEmpty();
        verifyNoInteractions(steps);
    }

    @Test
    void chargedIsTheStepsOwnSumAndZeroWhenTheLedgerHasNoEntry() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        when(credits.enabled()).thenReturn(true);
        when(credits.chargedForRunSteps(runId)).thenReturn(Map.of(first, 25L));
        when(credits.stepPrices(anyCollection())).thenReturn(Map.of("echo", 1L));
        when(steps.findByRunId(runId)).thenReturn(List.of(
                row(first, 1, "echo", null), row(second, 2, "echo", null)));

        Map<UUID, StepCredits> byStep = stepCredits.forRun(
                run(view(first, 1, "echo", List.of()), view(second, 2, "echo", List.of())));

        assertThat(byStep.get(first).charged()).isEqualTo(25L);
        assertThat(byStep.get(second).charged()).isZero();
    }

    @Test
    void anIterateStepCarriesItsItemChargesAndItemsAreNotCountedAnywhereElse() {
        UUID iterate = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID item1 = UUID.randomUUID();
        UUID item2 = UUID.randomUUID();
        UUID item3 = UUID.randomUUID();
        when(credits.enabled()).thenReturn(true);
        when(credits.chargedForRunSteps(runId)).thenReturn(Map.of(item1, 10L, item2, 10L, item3, 10L, other, 5L));
        when(credits.stepPrices(anyCollection())).thenReturn(Map.of("echo", 1L, "iterate", 0L));
        List<RunStep> rows = List.of(
                row(iterate, 1, "iterate", "{\"child\":{\"type\":\"echo\"},\"maxItems\":3}"),
                childRow(item1, iterate), childRow(item2, iterate), childRow(item3, iterate),
                row(other, 2, "echo", null));
        when(steps.findByRunId(runId)).thenReturn(rows);

        Map<UUID, StepCredits> byStep = stepCredits.forRun(run(
                view(iterate, 1, "iterate", List.of(child(item1, 0), child(item2, 1), child(item3, 2))),
                view(other, 2, "echo", List.of())));

        assertThat(byStep.get(iterate).charged()).isEqualTo(30L);
        assertThat(byStep.get(iterate).estimated()).isEqualTo(3L);
        assertThat(byStep.get(other).charged()).isEqualTo(5L);
        assertThat(byStep).containsOnlyKeys(iterate, other);
    }

    @Test
    void anIterateStepAlsoCarriesTheChargesOfItsItemsFromEarlierAttempts() {
        UUID iterate = UUID.randomUUID();
        UUID oldItem1 = UUID.randomUUID();
        UUID oldItem2 = UUID.randomUUID();
        UUID currentItem3 = UUID.randomUUID();
        when(credits.enabled()).thenReturn(true);
        when(credits.chargedForRunSteps(runId)).thenReturn(Map.of(oldItem1, 10L, oldItem2, 10L, currentItem3, 10L));
        when(credits.stepPrices(anyCollection())).thenReturn(Map.of("echo", 1L, "iterate", 0L));
        List<RunStep> rows = List.of(
                row(iterate, 1, "iterate", "{\"child\":{\"type\":\"echo\"},\"maxItems\":3}"),
                childRow(oldItem1, iterate), childRow(oldItem2, iterate), childRow(currentItem3, iterate));
        when(steps.findByRunId(runId)).thenReturn(rows);

        Map<UUID, StepCredits> byStep = stepCredits.forRun(
                run(view(iterate, 1, "iterate", List.of(child(currentItem3, 2)))));

        assertThat(byStep.get(iterate).charged()).isEqualTo(30L);
        assertThat(byStep.get(iterate).estimated()).isEqualTo(3L);
        assertThat(byStep).containsOnlyKeys(iterate);
    }

    @Test
    void aPinnedLlmTextStepIsPricedFromThePinStoredInTheRunNotTheWorkflow() {
        UUID step = UUID.randomUUID();
        when(credits.enabled()).thenReturn(true);
        when(credits.chargedForRunSteps(runId)).thenReturn(Map.of());
        resolves("gemini-a", "gemini-a", 25L);
        when(steps.findByRunId(runId)).thenReturn(List.of(
                row(step, 1, "llm.text", "{\"model\":\"gemini-a\"}")));

        Map<UUID, StepCredits> byStep = stepCredits.forRun(run(view(step, 1, "llm.text", List.of())));

        assertThat(byStep.get(step).estimated()).isEqualTo(25L);
    }

    @Test
    void aStepWhosePinnedModelHasNoPriceHasANullEstimateAndTheReadStillWorks() {
        UUID step = UUID.randomUUID();
        when(credits.enabled()).thenReturn(true);
        when(credits.chargedForRunSteps(runId)).thenReturn(Map.of(step, 7L));
        when(catalog.resolve(new ModelResolveRequest("llm.text", "gemini-x", null, "gemini-3.8-flash", true)))
                .thenReturn(new ModelResolution.Resolved("llm.text", "gemini-x", "gemini", "text"));
        when(credits.estimateLines(anyList())).thenThrow(new IllegalStateException("no price"));
        when(steps.findByRunId(runId)).thenReturn(List.of(
                row(step, 1, "llm.text", "{\"model\":\"gemini-x\"}")));

        Map<UUID, StepCredits> byStep = stepCredits.forRun(run(view(step, 1, "llm.text", List.of())));

        assertThat(byStep.get(step).estimated()).isNull();
        assertThat(byStep.get(step).charged()).isEqualTo(7L);
    }
}
