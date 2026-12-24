package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.cvcheck.api.CvCheckRunRecorder.RecordedCheck;
import com.flowcortex.workflow.api.WorkflowService;
import com.flowcortex.workflow.api.WorkflowView;
import com.flowcortex.workflow.api.WorkflowVisibility;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.RunStepStatus;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class CvCheckRunRecorderAdapterTest {

    private final WorkflowRepository workflows = mock(WorkflowRepository.class);
    private final WorkflowService workflowService = mock(WorkflowService.class);
    private final WorkflowRunRepository runs = mock(WorkflowRunRepository.class);
    private final RunStepRepository steps = mock(RunStepRepository.class);
    private final CvCheckRunRecorderAdapter adapter =
            new CvCheckRunRecorderAdapter(workflows, workflowService, runs, steps);

    @Test
    void recordsCompletedRunUnderExistingSeededCvCheckerWorkflow() {
        UUID workflowId = UUID.randomUUID();
        Workflow existing = mock(Workflow.class);
        when(existing.getId()).thenReturn(workflowId);
        when(existing.getName()).thenReturn("CV Checker (Evaluate & Recommend Jobs)");
        when(workflows.findAllVisibleTo(any())).thenReturn(List.of(existing));

        UUID runId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        Instant start = Instant.parse("2026-12-22T10:00:00Z");
        Instant end = Instant.parse("2026-12-22T10:00:05Z");

        adapter.recordCompleted(runId, ownerId, "CV_Nguyen_An.pdf", "CV_Nguyen_An.pdf",
                "{\"overallScore\":85}", start, end);

        ArgumentCaptor<WorkflowRun> runCaptor = ArgumentCaptor.forClass(WorkflowRun.class);
        ArgumentCaptor<RunStep> stepCaptor = ArgumentCaptor.forClass(RunStep.class);
        verify(runs).save(runCaptor.capture());
        verify(steps).save(stepCaptor.capture());
        verify(workflowService, never()).createWorkflow(any(), any(), eq(true), any());

        WorkflowRun savedRun = runCaptor.getValue();
        assertThat(savedRun.getId()).isEqualTo(runId);
        assertThat(savedRun.getWorkflowId()).isEqualTo(workflowId);
        assertThat(savedRun.getOwnerId()).isEqualTo(ownerId);
        assertThat(savedRun.getTitle()).isEqualTo("CV_Nguyen_An.pdf");
        assertThat(savedRun.getStatus()).isEqualTo(RunStatus.COMPLETED);
        assertThat(savedRun.getFinishedAt()).isEqualTo(end);

        RunStep savedStep = stepCaptor.getValue();
        assertThat(savedStep.getId()).isEqualTo(runId);
        assertThat(savedStep.getRunId()).isEqualTo(runId);
        assertThat(savedStep.getType()).isEqualTo(EvaluateCvStepExecutor.TYPE);
        assertThat(savedStep.getStatus()).isEqualTo(RunStepStatus.COMPLETED);
        assertThat(savedStep.getOutput()).isEqualTo("{\"overallScore\":85}");
    }

    private final UUID run = UUID.randomUUID();
    private final UUID owner = UUID.randomUUID();

    private WorkflowRun storedRun() {
        WorkflowRun stored = new WorkflowRun(run, UUID.randomUUID(), owner, "cv.pdf", Instant.EPOCH);
        stored.rename("cv.pdf");
        when(runs.findByIdAndOwnerId(run, owner)).thenReturn(Optional.of(stored));
        return stored;
    }

    private RunStep cvStep(String type) {
        RunStep step = new RunStep(run, run, (short) 1, type, "cv.pdf");
        step.markRunning(Instant.EPOCH);
        when(steps.findByRunIdOrderByStepOrderAsc(run)).thenReturn(List.of(step));
        return step;
    }

    @Test
    void readsTheReportAndTitleOfTheOwnersCompletedRun() {
        storedRun().markCompleted(Instant.EPOCH);
        cvStep(EvaluateCvStepExecutor.TYPE).markCompleted("cv.pdf", "{\"overallScore\":85}", Instant.EPOCH);

        assertThat(adapter.findCompletedReport(run, owner))
                .contains(new RecordedCheck("cv.pdf", "{\"overallScore\":85}"));
    }

    @Test
    void readsNothingForAnotherOwnerOrADeletedRun() {
        // Both are left out by findByIdAndOwnerId, the only read the adapter makes of a run.
        storedRun().markCompleted(Instant.EPOCH);
        cvStep(EvaluateCvStepExecutor.TYPE).markCompleted("cv.pdf", "{\"overallScore\":85}", Instant.EPOCH);

        assertThat(adapter.findCompletedReport(run, UUID.randomUUID())).isEmpty();
        when(runs.findByIdAndOwnerId(run, owner)).thenReturn(Optional.empty());
        assertThat(adapter.findCompletedReport(run, owner)).isEmpty();
    }

    @Test
    void readsNothingFromARunThatFailedOrStillRuns() {
        WorkflowRun stored = storedRun();
        cvStep(EvaluateCvStepExecutor.TYPE).markCompleted("cv.pdf", "{\"overallScore\":85}", Instant.EPOCH);

        assertThat(adapter.findCompletedReport(run, owner)).isEmpty();
        stored.markError("boom", Instant.EPOCH);
        assertThat(adapter.findCompletedReport(run, owner)).isEmpty();
    }

    @Test
    void readsNothingFromARunWithoutACompletedCvStep() {
        storedRun().markCompleted(Instant.EPOCH);
        cvStep("llm.text").markCompleted("in", "out", Instant.EPOCH);

        assertThat(adapter.findCompletedReport(run, owner)).isEmpty();
        cvStep(EvaluateCvStepExecutor.TYPE);
        assertThat(adapter.findCompletedReport(run, owner)).isEmpty();
    }

    @Test
    void createsFallbackWorkflowAndRecordsFailedRunWhenNoneSeeded() {
        UUID createdId = UUID.randomUUID();
        when(workflows.findAllVisibleTo(any())).thenReturn(List.of());
        when(workflowService.createWorkflow(any(), eq("CV Checker"), eq(true), any()))
                .thenReturn(new WorkflowView(createdId, UUID.randomUUID(), "CV Checker",
                        WorkflowVisibility.PUBLIC, Instant.now(), Instant.now(), List.of(),
                        true, "published", UUID.randomUUID(), 1));

        UUID runId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        Instant start = Instant.parse("2026-12-22T10:00:00Z");
        Instant end = Instant.parse("2026-12-22T10:00:02Z");

        adapter.recordFailed(runId, ownerId, "", "CV text", "unavailable", "LLM timeout", start, end);

        ArgumentCaptor<WorkflowRun> runCaptor = ArgumentCaptor.forClass(WorkflowRun.class);
        ArgumentCaptor<RunStep> stepCaptor = ArgumentCaptor.forClass(RunStep.class);
        verify(runs).save(runCaptor.capture());
        verify(steps).save(stepCaptor.capture());

        assertThat(runCaptor.getValue().getWorkflowId()).isEqualTo(createdId);
        assertThat(runCaptor.getValue().getTitle()).isEqualTo("CV Checker");
        assertThat(runCaptor.getValue().getStatus()).isEqualTo(RunStatus.ERROR);
        assertThat(runCaptor.getValue().getErrorMessage()).isEqualTo("LLM timeout");
        assertThat(stepCaptor.getValue().getStatus()).isEqualTo(RunStepStatus.ERROR);
        assertThat(stepCaptor.getValue().getErrorCode()).isEqualTo("unavailable");
    }
}
