package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.domain.ReviewTask;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.ScriptRevision;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.ReviewTaskRepository;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.ScriptRevisionRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

class ReviewCheckpointTransactionsTest {

    private static final Instant NOW = Instant.parse("2026-08-10T10:00:00Z");

    private ReviewTaskRepository reviewTaskRepository;
    private RunStepRepository runStepRepository;
    private WorkflowRunRepository workflowRunRepository;
    private ScriptRevisionRepository scriptRevisionRepository;
    private RunUpdates runUpdates;
    private ApplicationEventPublisher events;

    @BeforeEach
    void setUp() {
        reviewTaskRepository = mock(ReviewTaskRepository.class);
        runStepRepository = mock(RunStepRepository.class);
        workflowRunRepository = mock(WorkflowRunRepository.class);
        scriptRevisionRepository = mock(ScriptRevisionRepository.class);
        runUpdates = mock(RunUpdates.class);
        events = mock(ApplicationEventPublisher.class);
        when(reviewTaskRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(scriptRevisionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private ReviewCheckpointTransactions subject(boolean aiQuestions) {
        return new ReviewCheckpointTransactions(reviewTaskRepository, runStepRepository, workflowRunRepository,
                scriptRevisionRepository, runUpdates, new ReviewSettings(Duration.ofDays(7), aiQuestions), events);
    }

    @Test
    void pauseGuardsMissingRunStepNonPendingExistingTaskAndNonRunningRun() {
        ReviewCheckpointTransactions tx = subject(false);
        WorkflowRun run = new WorkflowRun(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "in", NOW);
        RunStep step = new RunStep(UUID.randomUUID(), run.getId(), (short) 1, HumanSteps.APPROVAL_CHECKPOINT);

        when(workflowRunRepository.findById(run.getId())).thenReturn(Optional.empty());
        assertThat(tx.pause(run, step, "p", NOW)).isFalse();

        when(workflowRunRepository.findById(run.getId())).thenReturn(Optional.of(run));
        when(runStepRepository.findById(step.getId())).thenReturn(Optional.empty());
        assertThat(tx.pause(run, step, "p", NOW)).isFalse();

        RunStep runningStep = new RunStep(step.getId(), run.getId(), (short) 1, HumanSteps.APPROVAL_CHECKPOINT);
        runningStep.markRunning(NOW);
        when(runStepRepository.findById(step.getId())).thenReturn(Optional.of(runningStep));
        assertThat(tx.pause(run, step, "p", NOW)).isFalse();

        when(runStepRepository.findById(step.getId())).thenReturn(Optional.of(step));
        when(reviewTaskRepository.findByRunStepId(step.getId())).thenReturn(Optional.of(new ReviewTask()));
        assertThat(tx.pause(run, step, "p", NOW)).isFalse();

        when(reviewTaskRepository.findByRunStepId(step.getId())).thenReturn(Optional.empty());
        run.markCompleted(NOW);
        assertThat(tx.pause(run, step, "p", NOW)).isFalse();
    }

    @Test
    void pauseCreatesQaTaskWithAiQuestionsAndWithoutAiQuestions() {
        WorkflowRun run1 = new WorkflowRun(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "in", NOW);
        RunStep qa1 = new RunStep(UUID.randomUUID(), run1.getId(), (short) 1, HumanSteps.QA_REVIEW);
        when(workflowRunRepository.findById(run1.getId())).thenReturn(Optional.of(run1));
        when(runStepRepository.findById(qa1.getId())).thenReturn(Optional.of(qa1));
        when(reviewTaskRepository.findByRunStepId(qa1.getId())).thenReturn(Optional.empty());

        assertThat(subject(true).pause(run1, qa1, "content", NOW)).isTrue();
        assertThat(run1.getStatus()).isEqualTo(RunStatus.WAITING_APPROVAL);
        ArgumentCaptor<ReviewTask> taskCaptor = ArgumentCaptor.forClass(ReviewTask.class);
        verify(reviewTaskRepository).save(taskCaptor.capture());
        assertThat(taskCaptor.getValue().getQuestionsState()).isEqualTo(ReviewTask.QUESTIONS_GENERATING);
        assertThat(taskCaptor.getValue().getQuestions()).isNull();
        verify(events).publishEvent(any(QaReviewOpenedEvent.class));
        verify(runUpdates).touched(run1.getId());

        WorkflowRun run2 = new WorkflowRun(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "in", NOW);
        RunStep qa2 = new RunStep(UUID.randomUUID(), run2.getId(), (short) 1, HumanSteps.QA_REVIEW);
        when(workflowRunRepository.findById(run2.getId())).thenReturn(Optional.of(run2));
        when(runStepRepository.findById(qa2.getId())).thenReturn(Optional.of(qa2));
        when(reviewTaskRepository.findByRunStepId(qa2.getId())).thenReturn(Optional.empty());

        assertThat(subject(false).pause(run2, qa2, "content", NOW)).isTrue();
        verify(events).publishEvent(any(QaReviewOpenedEvent.class));
    }

    @Test
    void pauseHandlesAdVideoScriptReviewAndKeyframeReview() {
        WorkflowRun adRun = new WorkflowRun(UUID.randomUUID(), AdVideoWorkflow.ID, UUID.randomUUID(), "in", NOW);
        RunStep scriptStep = new RunStep(UUID.randomUUID(), adRun.getId(), (short) 2,
                HumanSteps.APPROVAL_CHECKPOINT, null, "{bad-json", null);
        when(workflowRunRepository.findById(adRun.getId())).thenReturn(Optional.of(adRun));
        when(runStepRepository.findById(scriptStep.getId())).thenReturn(Optional.of(scriptStep));
        when(reviewTaskRepository.findByRunStepId(scriptStep.getId())).thenReturn(Optional.empty());

        assertThat(subject(false).pause(adRun, scriptStep, "{\"script\":\"Buy now\"}", NOW)).isTrue();
        verify(scriptRevisionRepository).save(any(ScriptRevision.class));

        WorkflowRun badScriptRun = new WorkflowRun(UUID.randomUUID(), AdVideoWorkflow.ID, UUID.randomUUID(), "in", NOW);
        RunStep badScriptStep = new RunStep(UUID.randomUUID(), badScriptRun.getId(), (short) 2,
                HumanSteps.APPROVAL_CHECKPOINT);
        when(workflowRunRepository.findById(badScriptRun.getId())).thenReturn(Optional.of(badScriptRun));
        when(runStepRepository.findById(badScriptStep.getId())).thenReturn(Optional.of(badScriptStep));
        when(reviewTaskRepository.findByRunStepId(badScriptStep.getId())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> subject(false).pause(badScriptRun, badScriptStep, "{\"script\":\" \"}", NOW))
                .isInstanceOf(IllegalArgumentException.class);

        WorkflowRun keyframeRun = new WorkflowRun(UUID.randomUUID(), AdVideoWorkflow.MC_ID, UUID.randomUUID(), "in", NOW);
        RunStep keyframeStep = new RunStep(UUID.randomUUID(), keyframeRun.getId(), (short) 3,
                HumanSteps.APPROVAL_CHECKPOINT, null, "{\"kind\":\"keyframe_review\"}", null);
        when(workflowRunRepository.findById(keyframeRun.getId())).thenReturn(Optional.of(keyframeRun));
        when(runStepRepository.findById(keyframeStep.getId())).thenReturn(Optional.of(keyframeStep));
        when(reviewTaskRepository.findByRunStepId(keyframeStep.getId())).thenReturn(Optional.empty());

        assertThat(subject(false).pause(keyframeRun, keyframeStep, "{\"frames\":[]}", NOW)).isTrue();
        verify(scriptRevisionRepository).save(any(ScriptRevision.class));
    }

    @Test
    void autoApproveHandlesGuardsScriptReviewAndStandardApproval() {
        ReviewCheckpointTransactions tx = subject(false);
        WorkflowRun run = new WorkflowRun(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "in", NOW);
        RunStep step = new RunStep(UUID.randomUUID(), run.getId(), (short) 1, HumanSteps.APPROVAL_CHECKPOINT);

        when(workflowRunRepository.findById(run.getId())).thenReturn(Optional.empty());
        assertThat(tx.autoApprove(run, step, "p", NOW)).isFalse();

        when(workflowRunRepository.findById(run.getId())).thenReturn(Optional.of(run));
        when(runStepRepository.findById(step.getId())).thenReturn(Optional.of(step));
        when(reviewTaskRepository.findByRunStepId(step.getId())).thenReturn(Optional.of(new ReviewTask()));
        assertThat(tx.autoApprove(run, step, "p", NOW)).isFalse();

        when(reviewTaskRepository.findByRunStepId(step.getId())).thenReturn(Optional.empty());
        when(runStepRepository.completePendingApproval(step.getId(), run.getId(), "p", NOW)).thenReturn(0);
        assertThat(tx.autoApprove(run, step, "p", NOW)).isFalse();

        when(runStepRepository.completePendingApproval(step.getId(), run.getId(), "p", NOW)).thenReturn(1);
        assertThat(tx.autoApprove(run, step, "p", NOW)).isTrue();
        verify(runUpdates).touched(run.getId());

        WorkflowRun adRun = new WorkflowRun(UUID.randomUUID(), AdVideoWorkflow.ID, UUID.randomUUID(), "in", NOW);
        RunStep adStep = new RunStep(UUID.randomUUID(), adRun.getId(), (short) 2, HumanSteps.APPROVAL_CHECKPOINT);
        when(workflowRunRepository.findById(adRun.getId())).thenReturn(Optional.of(adRun));
        when(runStepRepository.findById(adStep.getId())).thenReturn(Optional.of(adStep));
        when(reviewTaskRepository.findByRunStepId(adStep.getId())).thenReturn(Optional.empty());
        when(runStepRepository.completePendingApproval(eq(adStep.getId()), eq(adRun.getId()), any(), eq(NOW)))
                .thenReturn(1);

        assertThat(tx.autoApprove(adRun, adStep, "{\"script\":\"Great\"}", NOW)).isTrue();
        verify(scriptRevisionRepository).save(any(ScriptRevision.class));
    }

    @Test
    void resumeHandlesGuardsStandardAndAdVideoScriptReview() {
        ReviewCheckpointTransactions tx = subject(false);
        UUID taskId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        UUID revId = UUID.randomUUID();

        when(reviewTaskRepository.findById(taskId)).thenReturn(Optional.empty());
        assertThat(tx.resume(new ReviewTaskApprovedEvent(taskId, runId, "p", null), NOW)).isFalse();

        ReviewTask pendingTask = new ReviewTask(taskId, runId, stepId, "APPROVAL_CHECKPOINT", "p", NOW,
                NOW.plusSeconds(60), null);
        when(reviewTaskRepository.findById(taskId)).thenReturn(Optional.of(pendingTask));
        assertThat(tx.resume(new ReviewTaskApprovedEvent(taskId, runId, "p", null), NOW)).isFalse();

        ReviewTask approvedTask = new ReviewTask(taskId, runId, stepId, "APPROVAL_CHECKPOINT", "p", NOW,
                NOW.plusSeconds(60), null);
        approvedTask.approve(UUID.randomUUID(), "ok", NOW);
        when(reviewTaskRepository.findById(taskId)).thenReturn(Optional.of(approvedTask));

        WorkflowRun runningRun = new WorkflowRun(runId, UUID.randomUUID(), UUID.randomUUID(), "in", NOW);
        when(workflowRunRepository.findById(runId)).thenReturn(Optional.of(runningRun));
        assertThat(tx.resume(new ReviewTaskApprovedEvent(taskId, runId, "ok", null), NOW)).isFalse();

        runningRun.markWaitingApproval();
        RunStep step = new RunStep(stepId, runId, (short) 1, HumanSteps.APPROVAL_CHECKPOINT);
        when(runStepRepository.findById(stepId)).thenReturn(Optional.of(step));
        when(runStepRepository.completePendingApproval(stepId, runId, "ok", NOW)).thenReturn(0);
        assertThat(tx.resume(new ReviewTaskApprovedEvent(taskId, runId, "ok", null), NOW)).isFalse();

        when(runStepRepository.completePendingApproval(stepId, runId, "ok", NOW)).thenReturn(1);
        assertThat(tx.resume(new ReviewTaskApprovedEvent(taskId, runId, "ok", null), NOW)).isTrue();
        assertThat(runningRun.getStatus()).isEqualTo(RunStatus.RUNNING);
        verify(workflowRunRepository).save(runningRun);
        verify(runUpdates).touched(runId);

        WorkflowRun adRun = new WorkflowRun(UUID.randomUUID(), AdVideoWorkflow.ID, UUID.randomUUID(), "in", NOW);
        adRun.markWaitingApproval();
        RunStep adStep = new RunStep(UUID.randomUUID(), adRun.getId(), (short) 2, HumanSteps.APPROVAL_CHECKPOINT);
        ReviewTask adTask = new ReviewTask(UUID.randomUUID(), adRun.getId(), adStep.getId(),
                "APPROVAL_CHECKPOINT", "s", NOW, NOW.plusSeconds(60), null);
        adTask.attachRevision(revId, 0L);
        adTask.approveRevision(UUID.randomUUID(), revId, 0L, NOW);
        when(reviewTaskRepository.findById(adTask.getId())).thenReturn(Optional.of(adTask));
        when(workflowRunRepository.findById(adRun.getId())).thenReturn(Optional.of(adRun));
        when(runStepRepository.findById(adStep.getId())).thenReturn(Optional.of(adStep));

        assertThat(tx.resume(new ReviewTaskApprovedEvent(adTask.getId(), adRun.getId(), "s", UUID.randomUUID()), NOW))
                .isFalse();

        when(runStepRepository.completePendingApproval(eq(adStep.getId()), eq(adRun.getId()), any(), eq(NOW)))
                .thenReturn(1);
        assertThat(tx.resume(new ReviewTaskApprovedEvent(adTask.getId(), adRun.getId(), "s", revId), NOW)).isTrue();

        ReviewTask noRevTask = new ReviewTask(UUID.randomUUID(), adRun.getId(), adStep.getId(),
                "APPROVAL_CHECKPOINT", "s", NOW, NOW.plusSeconds(60), null);
        noRevTask.approve(UUID.randomUUID(), "s", NOW);
        adRun.markWaitingApproval();
        when(reviewTaskRepository.findById(noRevTask.getId())).thenReturn(Optional.of(noRevTask));
        assertThatThrownBy(() -> tx.resume(new ReviewTaskApprovedEvent(noRevTask.getId(), adRun.getId(), "s", null), NOW))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no revision ID");
    }

    @Test
    void resumeReturnsFalseWhenRunIsMissing() {
        ReviewCheckpointTransactions tx = subject(false);
        UUID taskId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        ReviewTask approvedTask = new ReviewTask(taskId, runId, UUID.randomUUID(), "APPROVAL_CHECKPOINT", "p", NOW,
                NOW.plusSeconds(60), null);
        approvedTask.approve(UUID.randomUUID(), "ok", NOW);
        when(reviewTaskRepository.findById(taskId)).thenReturn(Optional.of(approvedTask));
        when(workflowRunRepository.findById(runId)).thenReturn(Optional.empty());

        assertThat(tx.resume(new ReviewTaskApprovedEvent(taskId, runId, "ok", null), NOW)).isFalse();
        verify(runStepRepository, never()).completePendingApproval(any(), any(), any(), any());
    }
}
