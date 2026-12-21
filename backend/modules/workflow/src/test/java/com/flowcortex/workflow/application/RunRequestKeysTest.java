package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

class RunRequestKeysTest {

    private WorkflowRunRepository runs;
    private RunStepRepository runSteps;
    private StepExecutorRegistry registry;
    private RunViewFactsFactory facts;
    private UUID ownerId;

    @BeforeEach
    void setUp() {
        runs = mock(WorkflowRunRepository.class);
        runSteps = mock(RunStepRepository.class);
        registry = new StepExecutorRegistry(List.of(new EchoStepExecutor()));
        facts = RunViewFactsFactories.insightOff();
        ownerId = UUID.randomUUID();
    }

    @Test
    void existingReturnsEmptyWhenKeyNullOrNotFoundAndViewWhenFound() {
        assertThat(RunRequestKeys.existing(runs, runSteps, registry, k -> true, facts, ownerId, null)).isEmpty();
        verifyNoInteractions(runs);

        when(runs.findByOwnerIdAndRequestKey(ownerId, "k1")).thenReturn(Optional.empty());
        assertThat(RunRequestKeys.existing(runs, runSteps, registry, k -> true, facts, ownerId, "k1")).isEmpty();

        UUID runId = UUID.randomUUID();
        WorkflowRun run = new WorkflowRun(runId, UUID.randomUUID(), ownerId, "in", null, Instant.now(), "k1");
        RunStep step = new RunStep(UUID.randomUUID(), runId, (short) 1, "echo");
        when(runs.findByOwnerIdAndRequestKey(ownerId, "k1")).thenReturn(Optional.of(run));
        when(runSteps.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(List.of(step));
        when(runSteps.findCurrentChildren(runId)).thenReturn(List.of());

        Optional<RunView> found = RunRequestKeys.existing(runs, runSteps, registry, k -> true, facts, ownerId, "k1");
        assertThat(found).isPresent();
        assertThat(found.get().id()).isEqualTo(runId);
    }

    @Test
    void orWinnerReturnsStartResultOrRethrowsWhenKeyNull() {
        RunView created = mock(RunView.class);
        assertThat(RunRequestKeys.orWinner(() -> created, runs, runSteps, registry, k -> true, facts, ownerId, "k1"))
                .isSameAs(created);

        DataIntegrityViolationException dup = new DataIntegrityViolationException("dup");
        assertThatThrownBy(() -> RunRequestKeys.orWinner(() -> {
            throw dup;
        }, runs, runSteps, registry, k -> true, facts, ownerId, null)).isSameAs(dup);
    }

    @Test
    void orWinnerPollsUntilWinnerCommits() {
        UUID runId = UUID.randomUUID();
        WorkflowRun winnerRun = new WorkflowRun(runId, UUID.randomUUID(), ownerId, "in", null, Instant.now(), "k2");
        RunStep step = new RunStep(UUID.randomUUID(), runId, (short) 1, "echo");
        AtomicInteger attempts = new AtomicInteger();
        when(runs.findByOwnerIdAndRequestKey(ownerId, "k2")).thenAnswer(
                inv -> attempts.incrementAndGet() < 2 ? Optional.empty() : Optional.of(winnerRun));
        when(runSteps.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(List.of(step));
        when(runSteps.findCurrentChildren(runId)).thenReturn(List.of());

        RunView resolved = RunRequestKeys.orWinner(() -> {
            throw new DataIntegrityViolationException("race");
        }, runs, runSteps, registry, k -> true, facts, ownerId, "k2");

        assertThat(resolved.id()).isEqualTo(runId);
        assertThat(attempts.get()).isEqualTo(2);
    }

    @Test
    void orWinnerRethrowsAndRestoresInterruptWhenInterruptedDuringWait() {
        DataIntegrityViolationException dup = new DataIntegrityViolationException("race");
        when(runs.findByOwnerIdAndRequestKey(ownerId, "k3")).thenReturn(Optional.empty());

        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> RunRequestKeys.orWinner(() -> {
                throw dup;
            }, runs, runSteps, registry, k -> true, facts, ownerId, "k3")).isSameAs(dup);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void orWinnerRethrowsAfterDeadlineWhenWinnerNeverAppears() {
        DataIntegrityViolationException dup = new DataIntegrityViolationException("missing");
        when(runs.findByOwnerIdAndRequestKey(ownerId, "k4")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> RunRequestKeys.orWinner(() -> {
            throw dup;
        }, runs, runSteps, registry, k -> true, facts, ownerId, "k4")).isSameAs(dup);
    }
}
