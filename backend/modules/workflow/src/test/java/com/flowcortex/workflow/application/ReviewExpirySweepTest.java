package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.domain.ReviewTask;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.ReviewTaskRepository;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

class ReviewExpirySweepTest {

    private static final Instant NOW = Instant.parse("2026-08-10T12:00:00Z");

    private ReviewTaskRepository reviewTaskRepository;
    private RunStepRepository runStepRepository;
    private WorkflowRunRepository workflowRunRepository;
    private RunUpdates runUpdates;
    private SimpleMeterRegistry meters;
    private PlatformTransactionManager txManager;

    @BeforeEach
    void setUp() {
        reviewTaskRepository = mock(ReviewTaskRepository.class);
        runStepRepository = mock(RunStepRepository.class);
        workflowRunRepository = mock(WorkflowRunRepository.class);
        runUpdates = mock(RunUpdates.class);
        meters = new SimpleMeterRegistry();
        txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any(TransactionDefinition.class)))
                .thenAnswer(inv -> new SimpleTransactionStatus());
    }

    private ReviewExpirySweep sweep(Duration timeout) {
        return new ReviewExpirySweep(reviewTaskRepository, runStepRepository, workflowRunRepository, runUpdates,
                meters, Clock.fixed(NOW, ZoneOffset.UTC), txManager, timeout);
    }

    @Test
    void rejectsNonPositiveGeneratingTimeout() {
        assertThatThrownBy(() -> sweep(Duration.ZERO)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> sweep(Duration.ofSeconds(-1))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void sweepExpiresWaitingApprovalTaskAndCountsMetric() {
        UUID taskId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        ReviewTask task = new ReviewTask(taskId, runId, stepId, "APPROVAL_CHECKPOINT", "p",
                NOW.minusSeconds(120), NOW.minusSeconds(10), null);
        WorkflowRun run = new WorkflowRun(runId, UUID.randomUUID(), UUID.randomUUID(), "in", NOW.minusSeconds(120));
        run.markWaitingApproval();

        when(reviewTaskRepository.findOverdueIds(eq(NOW), any(Pageable.class))).thenReturn(List.of(taskId));
        when(reviewTaskRepository.findStaleGeneratingIds(eq(NOW.minus(Duration.ofMinutes(2))), any(Pageable.class)))
                .thenReturn(List.of());
        when(reviewTaskRepository.findById(taskId)).thenReturn(Optional.of(task));
        when(reviewTaskRepository.expireIfPending(taskId)).thenReturn(1);
        when(workflowRunRepository.findById(runId)).thenReturn(Optional.of(run));
        when(runStepRepository.failPendingApproval(stepId, runId, ReviewExpirySweep.CODE, ReviewExpirySweep.MESSAGE,
                NOW)).thenReturn(1);

        int ended = sweep(Duration.ofMinutes(2)).sweep();

        assertThat(ended).isEqualTo(1);
        assertThat(run.getStatus()).isEqualTo(RunStatus.ERROR);
        assertThat(meters.counter("workflow.review.expired").count()).isEqualTo(1.0);
        verify(workflowRunRepository).lockById(runId);
        verify(workflowRunRepository).save(run);
        verify(runUpdates).touched(runId);
    }

    @Test
    void sweepHandlesMissingTaskAlreadyDecidedAndNonWaitingRun() {
        UUID missingId = UUID.randomUUID();
        UUID racedId = UUID.randomUUID();
        UUID doneRunTaskId = UUID.randomUUID();
        UUID nullRunTaskId = UUID.randomUUID();

        UUID racedRunId = UUID.randomUUID();
        UUID doneRunId = UUID.randomUUID();
        UUID nullRunId = UUID.randomUUID();

        ReviewTask racedTask = new ReviewTask(racedId, racedRunId, UUID.randomUUID(), "APPROVAL_CHECKPOINT", "p",
                NOW, NOW, null);
        ReviewTask doneTask = new ReviewTask(doneRunTaskId, doneRunId, UUID.randomUUID(), "APPROVAL_CHECKPOINT", "p",
                NOW, NOW, null);
        ReviewTask nullRunTask = new ReviewTask(nullRunTaskId, nullRunId, UUID.randomUUID(), "APPROVAL_CHECKPOINT", "p",
                NOW, NOW, null);
        WorkflowRun completedRun = new WorkflowRun(doneRunId, UUID.randomUUID(), UUID.randomUUID(), "in", NOW);
        completedRun.markCompleted(NOW);

        when(reviewTaskRepository.findOverdueIds(eq(NOW), any(Pageable.class)))
                .thenReturn(List.of(missingId, racedId, doneRunTaskId, nullRunTaskId));
        when(reviewTaskRepository.findStaleGeneratingIds(any(), any(Pageable.class))).thenReturn(List.of());
        when(reviewTaskRepository.findById(missingId)).thenReturn(Optional.empty());
        when(reviewTaskRepository.findById(racedId)).thenReturn(Optional.of(racedTask));
        when(reviewTaskRepository.expireIfPending(racedId)).thenReturn(0);
        when(reviewTaskRepository.findById(doneRunTaskId)).thenReturn(Optional.of(doneTask));
        when(reviewTaskRepository.expireIfPending(doneRunTaskId)).thenReturn(1);
        when(workflowRunRepository.findById(doneRunId)).thenReturn(Optional.of(completedRun));
        when(reviewTaskRepository.findById(nullRunTaskId)).thenReturn(Optional.of(nullRunTask));
        when(reviewTaskRepository.expireIfPending(nullRunTaskId)).thenReturn(1);
        when(workflowRunRepository.findById(nullRunId)).thenReturn(Optional.empty());

        int ended = sweep(Duration.ofMinutes(2)).sweep();

        assertThat(ended).isEqualTo(2);
        verify(runStepRepository, never()).failPendingApproval(any(), any(), any(), any(), any());
        verify(runUpdates, never()).touched(any());
    }

    @Test
    void sweepCatchesStepMismatchAndContinuesNextTask() {
        UUID badTaskId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        ReviewTask task = new ReviewTask(badTaskId, runId, stepId, "APPROVAL_CHECKPOINT", "p", NOW, NOW, null);
        WorkflowRun waitingRun = new WorkflowRun(runId, UUID.randomUUID(), UUID.randomUUID(), "in", NOW);
        waitingRun.markWaitingApproval();

        when(reviewTaskRepository.findOverdueIds(eq(NOW), any(Pageable.class))).thenReturn(List.of(badTaskId));
        when(reviewTaskRepository.findStaleGeneratingIds(any(), any(Pageable.class))).thenReturn(List.of());
        when(reviewTaskRepository.findById(badTaskId)).thenReturn(Optional.of(task));
        when(reviewTaskRepository.expireIfPending(badTaskId)).thenReturn(1);
        when(workflowRunRepository.findById(runId)).thenReturn(Optional.of(waitingRun));
        when(runStepRepository.failPendingApproval(stepId, runId, ReviewExpirySweep.CODE, ReviewExpirySweep.MESSAGE,
                NOW)).thenReturn(0);

        int ended = sweep(Duration.ofMinutes(2)).sweep();

        assertThat(ended).isEqualTo(0);
        verify(txManager).rollback(any(TransactionStatus.class));
    }

    @Test
    void sweepClosesStaleGeneratingQuestionsAndSwallowsErrors() {
        UUID staleId = UUID.randomUUID();
        UUID missingId = UUID.randomUUID();
        UUID racedId = UUID.randomUUID();
        UUID failingId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();

        ReviewTask staleTask = new ReviewTask(staleId, runId, UUID.randomUUID(), "QA_REVIEW", "p", NOW, NOW,
                ReviewTask.QUESTIONS_GENERATING);
        ReviewTask racedTask = new ReviewTask(racedId, UUID.randomUUID(), UUID.randomUUID(), "QA_REVIEW", "p",
                NOW, NOW, ReviewTask.QUESTIONS_GENERATING);

        when(reviewTaskRepository.findOverdueIds(eq(NOW), any(Pageable.class))).thenReturn(List.of());
        when(reviewTaskRepository.findStaleGeneratingIds(eq(NOW.minus(Duration.ofMinutes(2))), any(Pageable.class)))
                .thenReturn(List.of(staleId, missingId, racedId, failingId));
        when(reviewTaskRepository.findById(staleId)).thenReturn(Optional.of(staleTask));
        when(reviewTaskRepository.storeQuestionsIfGenerating(staleId, QaQuestions.STANDARD_MARKER)).thenReturn(1);
        when(reviewTaskRepository.findById(missingId)).thenReturn(Optional.empty());
        when(reviewTaskRepository.findById(racedId)).thenReturn(Optional.of(racedTask));
        when(reviewTaskRepository.storeQuestionsIfGenerating(racedId, QaQuestions.STANDARD_MARKER)).thenReturn(0);
        when(reviewTaskRepository.findById(failingId)).thenThrow(new RuntimeException("db error"));

        int ended = sweep(Duration.ofMinutes(2)).sweep();

        assertThat(ended).isEqualTo(0);
        verify(runUpdates).touched(runId);
    }
}
