package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.domain.ReviewTask;
import com.flowcortex.workflow.domain.ReviewTaskStatus;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.RunStepStatus;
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
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

/**
 * {@link ReviewCheckpointTransactions#autoApprove} over mocked repositories: the step is completed
 * straight from {@code pending}, the review task is stored already approved, the run never leaves
 * {@code running}, and every lost race answers {@code false} without writing a task. The row lock
 * and the compare-and-set query run against Postgres in {@code ReviewCheckpointTransactionsIT}.
 */
class ReviewCheckpointAutoApproveTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final ReviewTaskRepository tasks = mock(ReviewTaskRepository.class);
    private final RunStepRepository steps = mock(RunStepRepository.class);
    private final WorkflowRunRepository runs = mock(WorkflowRunRepository.class);
    private final ScriptRevisionRepository revisions = mock(ScriptRevisionRepository.class);
    private final RunUpdates runUpdates = mock(RunUpdates.class);
    private final ReviewSettings settings = mock(ReviewSettings.class);
    private final ReviewCheckpointTransactions checkpoints = new ReviewCheckpointTransactions(tasks, steps, runs,
            revisions, runUpdates, settings, mock(ApplicationEventPublisher.class));

    private final UUID ownerId = UUID.randomUUID();

    ReviewCheckpointAutoApproveTest() {
        when(settings.expireAfter()).thenReturn(Duration.ofDays(7));
        when(tasks.save(any(ReviewTask.class))).thenAnswer(call -> call.getArgument(0));
        when(revisions.save(any(ScriptRevision.class))).thenAnswer(call -> call.getArgument(0));
        when(tasks.findByRunStepId(any())).thenReturn(Optional.empty());
    }

    private WorkflowRun run(UUID workflowId) {
        WorkflowRun run = new WorkflowRun(UUID.randomUUID(), workflowId, ownerId, "in", NOW);
        when(runs.findById(run.getId())).thenReturn(Optional.of(run));
        return run;
    }

    private RunStep checkpoint(WorkflowRun run, String config) {
        RunStep step = new RunStep(UUID.randomUUID(), run.getId(), (short) 2, HumanSteps.APPROVAL_CHECKPOINT, null,
                config, null);
        when(steps.findById(step.getId())).thenReturn(Optional.of(step));
        when(steps.completePendingApproval(eq(step.getId()), eq(run.getId()), any(), eq(NOW))).thenReturn(1);
        return step;
    }

    private String completedOutput(RunStep step) {
        ArgumentCaptor<String> output = ArgumentCaptor.forClass(String.class);
        verify(steps).completePendingApproval(eq(step.getId()), any(), output.capture(), eq(NOW));
        return output.getValue();
    }

    private ReviewTask savedTask() {
        ArgumentCaptor<ReviewTask> task = ArgumentCaptor.forClass(ReviewTask.class);
        verify(tasks, atLeastOnce()).save(task.capture());
        return task.getValue();
    }

    @Test
    void aScriptCheckpointIsApprovedWithItsRevisionAndTheOutputCarriesThatRevisionId() throws Exception {
        WorkflowRun run = run(AdVideoWorkflow.ID);
        RunStep step = checkpoint(run, "{\"autoApprove\":true}");

        boolean approved = checkpoints.autoApprove(run, step, "{\"script\":\"Hello buyers\"}", NOW);

        assertThat(approved).isTrue();
        ArgumentCaptor<ScriptRevision> revision = ArgumentCaptor.forClass(ScriptRevision.class);
        verify(revisions).save(revision.capture());
        JsonNode output = JSON.readTree(completedOutput(step));
        assertThat(output.get("script").asText()).isEqualTo("Hello buyers");
        assertThat(output.get("sourceRevisionId").asText()).isEqualTo(revision.getValue().getId().toString());
        ReviewTask task = savedTask();
        assertThat(task.getStatus()).isEqualTo(ReviewTaskStatus.APPROVED);
        assertThat(task.getApprovedRevisionId()).isEqualTo(revision.getValue().getId());
        assertThat(run.getStatus()).isEqualTo(RunStatus.RUNNING);
        verify(runUpdates).touched(run.getId());
    }

    @Test
    void aKeyframeReviewCheckpointIsApprovedWithoutARevisionAndKeepsItsPayloadAsTheOutput() {
        WorkflowRun run = run(AdVideoWorkflow.ID);
        RunStep step = checkpoint(run, "{\"kind\":\"keyframe_review\",\"autoApprove\":true}");

        boolean approved = checkpoints.autoApprove(run, step, "{\"keyframes\":[]}", NOW);

        assertThat(approved).isTrue();
        verify(revisions, never()).save(any());
        assertThat(completedOutput(step)).isEqualTo("{\"keyframes\":[]}");
        ReviewTask task = savedTask();
        assertThat(task.getStatus()).isEqualTo(ReviewTaskStatus.APPROVED);
        assertThat(task.getApprovedRevisionId()).isNull();
        assertThat(run.getStatus()).isEqualTo(RunStatus.RUNNING);
    }

    @Test
    void aCheckpointOfAnotherWorkflowIsApprovedWithItsPayloadAsTheOutput() {
        WorkflowRun run = run(UUID.randomUUID());
        RunStep step = checkpoint(run, "{\"autoApprove\":true}");

        boolean approved = checkpoints.autoApprove(run, step, "Draft post", NOW);

        assertThat(approved).isTrue();
        verify(revisions, never()).save(any());
        assertThat(completedOutput(step)).isEqualTo("Draft post");
        assertThat(savedTask().getStatus()).isEqualTo(ReviewTaskStatus.APPROVED);
    }

    @Test
    void aMissingRunOrStepIsALostRaceThatWritesNothing() {
        WorkflowRun run = new WorkflowRun(UUID.randomUUID(), AdVideoWorkflow.ID, ownerId, "in", NOW);
        RunStep step = new RunStep(UUID.randomUUID(), run.getId(), (short) 2, HumanSteps.APPROVAL_CHECKPOINT);
        when(runs.findById(run.getId())).thenReturn(Optional.empty());
        when(steps.findById(step.getId())).thenReturn(Optional.of(step));

        assertThat(checkpoints.autoApprove(run, step, "{\"script\":\"s\"}", NOW)).isFalse();

        WorkflowRun present = run(AdVideoWorkflow.ID);
        RunStep gone = new RunStep(UUID.randomUUID(), present.getId(), (short) 2, HumanSteps.APPROVAL_CHECKPOINT);
        when(steps.findById(gone.getId())).thenReturn(Optional.empty());

        assertThat(checkpoints.autoApprove(present, gone, "{\"script\":\"s\"}", NOW)).isFalse();

        verify(steps, never()).completePendingApproval(any(), any(), any(), any());
        verify(tasks, never()).save(any());
    }

    @Test
    void aRunThatIsNoLongerRunningIsALostRaceThatWritesNothing() {
        WorkflowRun run = run(AdVideoWorkflow.ID);
        RunStep step = checkpoint(run, "{\"autoApprove\":true}");
        assertThat(run.markWaitingApproval()).isTrue();

        assertThat(checkpoints.autoApprove(run, step, "{\"script\":\"s\"}", NOW)).isFalse();

        verify(steps, never()).completePendingApproval(any(), any(), any(), any());
        verify(tasks, never()).save(any());
        verify(runUpdates, never()).touched(any());
    }

    @Test
    void aStepThatIsNoLongerPendingIsALostRaceThatWritesNothing() {
        WorkflowRun run = run(AdVideoWorkflow.ID);
        RunStep step = mock(RunStep.class);
        when(step.getId()).thenReturn(UUID.randomUUID());
        when(step.getStatus()).thenReturn(RunStepStatus.SKIPPED);
        when(steps.findById(step.getId())).thenReturn(Optional.of(step));

        assertThat(checkpoints.autoApprove(run, step, "{\"script\":\"s\"}", NOW)).isFalse();

        verify(steps, never()).completePendingApproval(any(), any(), any(), any());
        verify(tasks, never()).save(any());
    }

    @Test
    void aStepThatAlreadyHasAReviewTaskIsALostRaceThatWritesNothing() {
        WorkflowRun run = run(AdVideoWorkflow.ID);
        RunStep step = checkpoint(run, "{\"autoApprove\":true}");
        when(tasks.findByRunStepId(step.getId())).thenReturn(Optional.of(mock(ReviewTask.class)));

        assertThat(checkpoints.autoApprove(run, step, "{\"script\":\"s\"}", NOW)).isFalse();

        verify(steps, never()).completePendingApproval(any(), any(), any(), any());
        verify(tasks, never()).save(any());
    }

    @Test
    void aLostCompletionCompareAndSetWritesNoTaskAndNoRevision() {
        WorkflowRun run = run(AdVideoWorkflow.ID);
        RunStep step = checkpoint(run, "{\"autoApprove\":true}");
        when(steps.completePendingApproval(eq(step.getId()), eq(run.getId()), any(), eq(NOW))).thenReturn(0);

        assertThat(checkpoints.autoApprove(run, step, "{\"script\":\"s\"}", NOW)).isFalse();

        verify(tasks, never()).save(any());
        verify(revisions, never()).save(any());
        verify(runUpdates, never()).touched(any());
        assertThat(run.getStatus()).isEqualTo(RunStatus.RUNNING);
    }
}
