package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.api.RunStartGuard;
import com.flowcortex.workflow.api.RunStartGuard.StartContext;
import com.flowcortex.workflow.api.RunStartGuard.StepDef;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepOutputVersionRepository;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@link RunResumption} over mocked repositories: that a step of an iterate step whose child cannot run is
 * refused on every resume path, and that an iterate step is not re-armed while its items still run.
 */
class RunResumptionTest {

    private static final Instant NOW = Instant.parse("2026-11-22T10:00:00Z");
    private static final String TTS_CHILD = "{\"child\":{\"type\":\"tts\"}}";

    private final WorkflowRepository workflowRepository = mock(WorkflowRepository.class);
    private final WorkflowRunRepository workflowRunRepository = mock(WorkflowRunRepository.class);
    private final RunStepRepository runStepRepository = mock(RunStepRepository.class);
    private final MediaJobs mediaJobs = mock(MediaJobs.class);
    private final TransactionTemplate transactionTemplate = mock(TransactionTemplate.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);

    private final UUID ownerId = UUID.randomUUID();
    private final UUID workflowId = UUID.randomUUID();
    private final UUID runId = UUID.randomUUID();

    private RunResumption resumption(boolean ttsAvailable) {
        return resumption(ttsAvailable, List.of());
    }

    private RunResumption resumption(boolean ttsAvailable, List<RunStartGuard> guards) {
        StepExecutor iterate = mock(StepExecutor.class);
        when(iterate.type()).thenReturn("iterate");
        when(iterate.mode()).thenReturn(StepExecutor.Mode.FANOUT);
        when(iterate.available()).thenReturn(true);
        StepExecutor tts = mock(StepExecutor.class);
        when(tts.type()).thenReturn("tts");
        when(tts.mode()).thenReturn(StepExecutor.Mode.INLINE);
        when(tts.available()).thenReturn(ttsAvailable);
        when(tts.unavailableRefusal()).thenCallRealMethod();
        doAnswer(call -> {
            Consumer<TransactionStatus> body = call.getArgument(0);
            body.accept(null);
            return null;
        }).when(transactionTemplate).executeWithoutResult(any());
        return new RunResumption(workflowRepository, workflowRunRepository, runStepRepository,
                mock(RunStepOutputVersionRepository.class), new StepExecutorRegistry(List.of(iterate, tts)),
                mediaJobs, transactionTemplate, mock(RunUpdates.class), new RunStartGuards(guards), events,
                RunViewFactsFactories.insightOff(), mock(DeliveryRepeats.class), true);
    }

    /** A failed run whose one step is an iterate step over {@code tts} items, in {@code status}. */
    private RunStep givenFailedIterateRun(boolean stepFailed) {
        WorkflowRun run = new WorkflowRun(runId, workflowId, ownerId, "in", NOW);
        run.markError("item 0 failed", NOW);
        RunStep step = new RunStep(UUID.randomUUID(), runId, (short) 1, "iterate", null, TTS_CHILD, null);
        if (stepFailed) {
            step.markRunning(NOW);
            step.markError("in", "iterate_item_failed", "item 0 failed", NOW);
        }
        when(workflowRunRepository.findByIdAndOwnerId(runId, ownerId)).thenReturn(Optional.of(run));
        when(runStepRepository.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(List.of(step));
        when(workflowRepository.findVisibleTo(workflowId, ownerId))
                .thenReturn(Optional.of(new Workflow(workflowId, ownerId, "Demo", false)));
        return step;
    }

    @Test
    void retryingAStepIsRefusedWhenAnIterateStepsChildTypeIsUnavailable() {
        RunStep step = givenFailedIterateRun(true);

        assertThatThrownBy(() -> resumption(false).retryStep(ownerId, runId, step.getId(), false))
                .isInstanceOf(DubDisabledException.class);

        verify(runStepRepository, never()).reArm(any(), any(), anyShort(), any());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void executingAStepIsRefusedWhenAnIterateStepsChildTypeIsUnavailable() {
        RunStep step = givenFailedIterateRun(false);

        assertThatThrownBy(() -> resumption(false).executeStep(ownerId, runId, step.getId(), false))
                .isInstanceOf(DubDisabledException.class);

        verify(workflowRunRepository, never()).reopen(any(), any());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void noStepOfAFilmRunCanBeRetriedResetOrExecutedByItsOwner() {
        when(workflowRunRepository.findByIdAndOwnerId(runId, ownerId)).thenReturn(java.util.Optional.of(
                new com.flowcortex.workflow.domain.WorkflowRun(runId,
                        com.flowcortex.workflow.api.FilmWorkflow.ID, ownerId, "in", java.time.Instant.EPOCH)));
        UUID stepId = UUID.randomUUID();

        for (org.assertj.core.api.ThrowableAssert.ThrowingCallable action
                : java.util.List.<org.assertj.core.api.ThrowableAssert.ThrowingCallable>of(
                        () -> resumption(false).retryStep(ownerId, runId, stepId, true),
                        () -> resumption(false).resetStep(ownerId, runId, stepId),
                        () -> resumption(false).executeStep(ownerId, runId, stepId, true))) {
            assertThatThrownBy(action).isInstanceOf(com.flowcortex.shared.web.LocalizedStatusException.class);
        }

        verify(runStepRepository, never()).reArm(any(), any(), anyShort(), any());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void retryingARunIsRefusedWhenAnIterateStepsChildTypeIsUnavailable() {
        givenFailedIterateRun(true);

        assertThatThrownBy(() -> resumption(false).retryRun(ownerId, runId, null, true, false))
                .isInstanceOf(DubDisabledException.class);

        verify(workflowRunRepository, never()).save(any());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void retryingAnIterateStepIsRefusedWhileAnItemOfAnEarlierAttemptStillRuns() {
        RunStep step = givenFailedIterateRun(true);
        when(runStepRepository.countRunningChildrenOfAnyAttempt(step.getId())).thenReturn(1L);

        assertThatThrownBy(() -> resumption(true).retryStep(ownerId, runId, step.getId(), false))
                .isInstanceOf(ConflictException.class);

        verify(runStepRepository, never()).reArm(any(), any(), anyShort(), any());
        verify(workflowRunRepository, never()).reopen(any(), any());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void resettingAnIterateStepIsRefusedWhileAnItemOfAnEarlierAttemptStillRuns() {
        RunStep step = givenFailedIterateRun(true);
        when(runStepRepository.countRunningChildrenOfAnyAttempt(step.getId())).thenReturn(2L);

        assertThatThrownBy(() -> resumption(true).resetStep(ownerId, runId, step.getId()))
                .isInstanceOf(ConflictException.class);

        verify(runStepRepository, never()).reArm(any(), any(), anyShort(), any());
    }

    @Test
    void retryingAStepAsksTheStartGuardsOnceForThatStepWithTheAcknowledgement() {
        RunStep step = givenFailedIterateRun(true);
        RunStartGuard guard = mock(RunStartGuard.class);
        when(runStepRepository.reArm(eq(step.getId()), eq(runId), eq(step.getAttempt()), any())).thenReturn(1);
        when(workflowRunRepository.reopen(runId, ownerId)).thenReturn(1);

        resumption(true, List.of(guard)).retryStep(ownerId, runId, step.getId(), true);

        verify(guard).check(eq(ownerId), eq(workflowId), eq(List.of(new StepDef(1, "iterate", "iterate", TTS_CHILD, null))),
                eq(new StartContext(true)));
        verify(guard, times(1)).check(any(), any(), any(), any());
    }

    @Test
    void executingAStepAsksTheStartGuardsOnceForThatStepWithTheAcknowledgement() {
        RunStep step = givenFailedIterateRun(false);
        RunStartGuard guard = mock(RunStartGuard.class);
        when(workflowRunRepository.reopen(runId, ownerId)).thenReturn(1);

        resumption(true, List.of(guard)).executeStep(ownerId, runId, step.getId(), false);

        verify(guard).check(eq(ownerId), eq(workflowId), eq(List.of(new StepDef(1, "iterate", "iterate", TTS_CHILD, null))),
                eq(new StartContext(false)));
        verify(guard, times(1)).check(any(), any(), any(), any());
    }

    @Test
    void resettingAStepNeverAsksTheStartGuards() {
        RunStep step = givenFailedIterateRun(true);
        RunStartGuard guard = mock(RunStartGuard.class);
        when(runStepRepository.reArm(eq(step.getId()), eq(runId), eq(step.getAttempt()), any())).thenReturn(1);

        resumption(true, List.of(guard)).resetStep(ownerId, runId, step.getId());

        verify(guard, never()).check(any(), any(), any(), any());
    }

    @Test
    void aRefusingStartGuardLeavesTheStepAsItWas() {
        RunStep step = givenFailedIterateRun(true);
        RunStartGuard guard = mock(RunStartGuard.class);
        doThrow(new IllegalStateException("402")).when(guard).check(any(), any(), any(), any());

        assertThatThrownBy(() -> resumption(true, List.of(guard)).retryStep(ownerId, runId, step.getId(), false))
                .isInstanceOf(IllegalStateException.class);

        verify(runStepRepository, never()).reArm(any(), any(), anyShort(), any());
        verify(workflowRunRepository, never()).reopen(any(), any());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void retryingAnIterateStepIsPricedAtTheItemsThatRunAgainNotAtItsCeiling() {
        String config = "{\"child\":{\"type\":\"tts\"},\"maxItems\":50}";
        WorkflowRun run = new WorkflowRun(runId, workflowId, ownerId, "in", NOW);
        run.markError("item 2 failed", NOW);
        RunStep step = new RunStep(UUID.randomUUID(), runId, (short) 1, "iterate", null, config, null);
        step.markRunning(NOW);
        step.markError("[\"a\",\"b\",\"c\"]", "iterate_item_failed", "item 2 failed", NOW);
        // Items 0 and 1 completed on the same input, item 2 failed: only one item runs again.
        RunStep first = completedChild(step, 0, "a");
        RunStep second = completedChild(step, 1, "b");
        when(workflowRunRepository.findByIdAndOwnerId(runId, ownerId)).thenReturn(Optional.of(run));
        when(runStepRepository.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(List.of(step));
        when(runStepRepository.findLatestCompletedChildren(step.getId(), (short) 2))
                .thenReturn(List.of(first, second));
        when(workflowRepository.findVisibleTo(workflowId, ownerId))
                .thenReturn(Optional.of(new Workflow(workflowId, ownerId, "Demo", false)));
        when(runStepRepository.reArm(eq(step.getId()), eq(runId), eq(step.getAttempt()), any())).thenReturn(1);
        when(workflowRunRepository.reopen(runId, ownerId)).thenReturn(1);
        RunStartGuard guard = mock(RunStartGuard.class);

        resumption(true, List.of(guard)).retryStep(ownerId, runId, step.getId(), false);

        String priced = "{\"child\":{\"type\":\"tts\"},\"maxItems\":1}";
        verify(guard).check(eq(ownerId), eq(workflowId), eq(List.of(new StepDef(1, "iterate", "iterate", priced, null))),
                eq(new StartContext(false)));
    }

    @Test
    void retryingAnIterateStepWhoseItemsAllCarryOverAsksNoCreditCheckEvenAtZeroBalance() {
        String config = "{\"child\":{\"type\":\"tts\"},\"maxItems\":50}";
        WorkflowRun run = new WorkflowRun(runId, workflowId, ownerId, "in", NOW);
        run.markError("the step failed", NOW);
        RunStep step = new RunStep(UUID.randomUUID(), runId, (short) 1, "iterate", null, config, null);
        step.markRunning(NOW);
        step.markError("[\"a\",\"b\"]", "iterate_item_failed", "the step failed", NOW);
        when(workflowRunRepository.findByIdAndOwnerId(runId, ownerId)).thenReturn(Optional.of(run));
        when(runStepRepository.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(List.of(step));
        when(runStepRepository.findLatestCompletedChildren(step.getId(), (short) 2))
                .thenReturn(List.of(completedChild(step, 0, "a"), completedChild(step, 1, "b")));
        when(workflowRepository.findVisibleTo(workflowId, ownerId))
                .thenReturn(Optional.of(new Workflow(workflowId, ownerId, "Demo", false)));
        when(runStepRepository.reArm(eq(step.getId()), eq(runId), eq(step.getAttempt()), any())).thenReturn(1);
        when(workflowRunRepository.reopen(runId, ownerId)).thenReturn(1);
        RunStartGuard zeroBalance = mock(RunStartGuard.class);
        doThrow(new IllegalStateException("402")).when(zeroBalance).check(any(), any(), any(), any());

        resumption(true, List.of(zeroBalance)).retryStep(ownerId, runId, step.getId(), false);

        verify(zeroBalance, never()).check(any(), any(), any(), any());
        verify(runStepRepository).reArm(eq(step.getId()), eq(runId), eq(step.getAttempt()), any());
    }

    private RunStep completedChild(RunStep parent, int index, String input) {
        RunStep child = RunStep.child(runId, (short) 1, "tts", parent.getId(), (short) 1, (short) index, input);
        child.markRunning(NOW);
        child.markCompleted(input, "out", NOW);
        return child;
    }

    @Test
    void aZeroBalanceDoesNotHideAnItemsRunningRefusal() {
        RunStep step = givenFailedIterateRun(true);
        RunStartGuard guard = mock(RunStartGuard.class);
        doThrow(new IllegalStateException("402")).when(guard).check(any(), any(), any(), any());
        when(runStepRepository.countRunningChildrenOfAnyAttempt(step.getId())).thenReturn(1L);

        assertThatThrownBy(() -> resumption(true, List.of(guard)).retryStep(ownerId, runId, step.getId(), false))
                .isInstanceOf(ConflictException.class);

        verify(guard, never()).check(any(), any(), any(), any());
    }

    @Test
    void aZeroBalanceDoesNotHideASiblingClipFailedRefusal() {
        UUID adVideoId = AdVideoWorkflow.ID;
        WorkflowRun run = new WorkflowRun(runId, adVideoId, ownerId, "in", NOW);
        run.markError("clip failed", NOW);
        List<RunStep> steps = new java.util.ArrayList<>();
        for (int order = 1; order <= 6; order++) {
            String type = order == 3 ? "generate_storyboard" : order >= 5 ? "generate_video" : "generate_speech";
            String ref = order == 3 ? "{step:2}" : order >= 5 ? "{step:3.scenes}" : null;
            RunStep step = new RunStep(UUID.randomUUID(), runId, (short) order, type, null, null, ref);
            step.markRunning(NOW);
            if (order < 5) {
                step.markCompleted("in", "out", NOW);
            } else {
                // Both clips failed for their own reason: resuming one may not re-arm the other unasked.
                step.markError("in", "provider_error", "clip failed", NOW);
            }
            steps.add(step);
        }
        when(workflowRunRepository.findByIdAndOwnerId(runId, ownerId)).thenReturn(Optional.of(run));
        when(runStepRepository.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(steps);
        RunStartGuard guard = mock(RunStartGuard.class);
        doThrow(new IllegalStateException("402")).when(guard).check(any(), any(), any(), any());

        assertThatThrownBy(() -> resumption(true, List.of(guard)).retryStep(ownerId, runId, steps.get(4).getId(), false))
                .isInstanceOf(ConflictException.class)
                .extracting(error -> ((ConflictException) error).getCode())
                .isEqualTo("workflow.runStep.siblingClipFailed");

        verify(guard, never()).check(any(), any(), any(), any());
    }

    @Test
    void retryingAnIterateStepRunsOnceNoItemIsRunning() {
        RunStep step = givenFailedIterateRun(true);
        when(runStepRepository.countRunningChildrenOfAnyAttempt(step.getId())).thenReturn(0L);
        when(runStepRepository.reArm(eq(step.getId()), eq(runId), eq(step.getAttempt()), any())).thenReturn(1);
        when(workflowRunRepository.reopen(runId, ownerId)).thenReturn(1);

        resumption(true).retryStep(ownerId, runId, step.getId(), false);

        verify(runStepRepository).reArm(eq(step.getId()), eq(runId), eq(step.getAttempt()), any());
        verify(workflowRunRepository).reopen(runId, ownerId);
    }
}
