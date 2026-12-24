package com.flowcortex.workflow.application;

import com.flowcortex.cvcheck.api.CvCheckRunRecorder;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.WorkflowService;
import com.flowcortex.workflow.api.WorkflowView;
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
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class CvCheckRunRecorderAdapter implements CvCheckRunRecorder {

    private static final UUID SYSTEM_CV_WORKFLOW_OWNER_ID =
            UUID.fromString("00000000-0000-0000-0000-00000000d3d0");
    private static final String CANONICAL_WORKFLOW_NAME = "CV Checker";
    private static final Set<String> KNOWN_WORKFLOW_NAMES = Set.of(
            "cv checker (evaluate & recommend jobs)",
            "cv checker");
    private static final int MAX_TITLE_LENGTH = 120;
    private static final int MAX_INPUT_LENGTH = 255;

    private final WorkflowRepository workflows;
    private final WorkflowService workflowService;
    private final WorkflowRunRepository runs;
    private final RunStepRepository steps;

    CvCheckRunRecorderAdapter(
            WorkflowRepository workflows,
            WorkflowService workflowService,
            WorkflowRunRepository runs,
            RunStepRepository steps) {
        this.workflows = workflows;
        this.workflowService = workflowService;
        this.runs = runs;
        this.steps = steps;
    }

    @Override
    @Transactional
    public void recordCompleted(
            UUID runId,
            UUID ownerId,
            String title,
            String inputSummary,
            String reportJson,
            Instant startedAt,
            Instant finishedAt) {
        UUID workflowId = resolveCvWorkflowId();
        String safeInput = truncate(inputSummary, MAX_INPUT_LENGTH);
        WorkflowRun run = new WorkflowRun(runId, workflowId, ownerId, safeInput, startedAt);
        run.rename(normalizeTitle(title));
        run.markCompleted(finishedAt);
        runs.save(run);

        RunStep step = new RunStep(runId, runId, (short) 1, EvaluateCvStepExecutor.TYPE, safeInput);
        step.markRunning(startedAt);
        step.markCompleted(safeInput, reportJson, finishedAt);
        steps.save(step);
    }

    @Override
    @Transactional
    public void recordFailed(
            UUID runId,
            UUID ownerId,
            String title,
            String inputSummary,
            String errorCode,
            String errorMessage,
            Instant startedAt,
            Instant finishedAt) {
        UUID workflowId = resolveCvWorkflowId();
        String safeInput = truncate(inputSummary, MAX_INPUT_LENGTH);
        String safeError = errorMessage == null || errorMessage.isBlank() ? errorCode : errorMessage;
        WorkflowRun run = new WorkflowRun(runId, workflowId, ownerId, safeInput, startedAt);
        run.rename(normalizeTitle(title));
        run.markError(safeError, finishedAt);
        runs.save(run);

        RunStep step = new RunStep(runId, runId, (short) 1, EvaluateCvStepExecutor.TYPE, safeInput);
        step.markRunning(startedAt);
        step.markError(safeInput, errorCode, safeError, finishedAt);
        steps.save(step);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RecordedCheck> findCompletedReport(UUID runId, UUID ownerId) {
        // findByIdAndOwnerId leaves out deleted runs.
        return runs.findByIdAndOwnerId(runId, ownerId)
                .filter(run -> run.getStatus() == RunStatus.COMPLETED)
                .flatMap(run -> steps.findByRunIdOrderByStepOrderAsc(runId).stream()
                        .filter(step -> EvaluateCvStepExecutor.TYPE.equals(step.getType())
                                && step.getStatus() == RunStepStatus.COMPLETED
                                && step.getOutput() != null && !step.getOutput().isBlank())
                        .findFirst()
                        .map(step -> new RecordedCheck(run.getTitle(), step.getOutput())));
    }

    private UUID resolveCvWorkflowId() {
        return workflows.findAllVisibleTo(SYSTEM_CV_WORKFLOW_OWNER_ID).stream()
                .filter(CvCheckRunRecorderAdapter::isCvCheckerWorkflow)
                .map(Workflow::getId)
                .findFirst()
                .orElseGet(this::createFallbackWorkflow);
    }

    private UUID createFallbackWorkflow() {
        WorkflowView created = workflowService.createWorkflow(
                SYSTEM_CV_WORKFLOW_OWNER_ID,
                CANONICAL_WORKFLOW_NAME,
                true,
                List.of(
                        new NewWorkflowStep("Evaluate CV", EvaluateCvStepExecutor.TYPE, null),
                        new NewWorkflowStep("Recommend Jobs", RecommendJobsStepExecutor.TYPE, "{step:1.output}")));
        return created.id();
    }

    private static boolean isCvCheckerWorkflow(Workflow workflow) {
        return workflow.getName() != null
                && KNOWN_WORKFLOW_NAMES.contains(workflow.getName().trim().toLowerCase());
    }

    private static String normalizeTitle(String title) {
        if (title == null || title.isBlank()) {
            return CANONICAL_WORKFLOW_NAME;
        }
        return truncate(title.strip(), MAX_TITLE_LENGTH);
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
