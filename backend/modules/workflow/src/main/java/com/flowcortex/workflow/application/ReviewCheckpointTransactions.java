package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.RunStepStatus;
import com.flowcortex.workflow.domain.ReviewTask;
import com.flowcortex.workflow.domain.ReviewTaskStatus;
import com.flowcortex.workflow.domain.ScriptRevision;
import com.flowcortex.workflow.infrastructure.ReviewTaskRepository;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.ScriptRevisionRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
class ReviewCheckpointTransactions {

    private final ReviewTaskRepository reviewTaskRepository;
    private final RunStepRepository runStepRepository;
    private final WorkflowRunRepository workflowRunRepository;
    private final ScriptRevisionRepository scriptRevisionRepository;
    private final RunUpdates runUpdates;
    private final ReviewSettings settings;
    private final ApplicationEventPublisher events;
    /**
     * Its own plain mapper, like {@link InputResolver}: this module runs on Jackson 2 while Boot 4's
     * context publishes a Jackson 3 {@code tools.jackson} bean, so injecting one would not resolve.
     */
    private final ObjectMapper json = new ObjectMapper();

    ReviewCheckpointTransactions(ReviewTaskRepository reviewTaskRepository,
            RunStepRepository runStepRepository, WorkflowRunRepository workflowRunRepository,
            ScriptRevisionRepository scriptRevisionRepository, RunUpdates runUpdates, ReviewSettings settings,
            ApplicationEventPublisher events) {
        this.reviewTaskRepository = reviewTaskRepository;
        this.runStepRepository = runStepRepository;
        this.workflowRunRepository = workflowRunRepository;
        this.scriptRevisionRepository = scriptRevisionRepository;
        this.runUpdates = runUpdates;
        this.settings = settings;
        this.events = events;
    }

    /**
     * Opens the review of a pending checkpoint step. The caller's entities only name the run and the
     * step: both are re-read under the run's row lock, the lock a stop takes first, so a run stopped
     * after the caller read it stays stopped and gets no review task.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    boolean pause(WorkflowRun runSnapshot, RunStep stepSnapshot, String payload, Instant now) {
        workflowRunRepository.lockById(runSnapshot.getId());
        WorkflowRun run = workflowRunRepository.findById(runSnapshot.getId()).orElse(null);
        RunStep step = runStepRepository.findById(stepSnapshot.getId()).orElse(null);
        if (run == null || step == null || step.getStatus() != RunStepStatus.PENDING) {
            return false;
        }
        if (reviewTaskRepository.findByRunStepId(step.getId()).isPresent()) {
            return false;
        }
        if (!run.markWaitingApproval()) {
            return false;
        }
        boolean scriptReview = isScriptReviewCheckpoint(run, step);
        String reviewPayload = scriptReview ? scriptFrom(payload) : payload;
        boolean qa = HumanSteps.QA_REVIEW.equals(step.getType());
        boolean writeQuestions = qa && settings.aiQuestionsEnabled();
        String questionsState = !qa ? null
                : writeQuestions ? ReviewTask.QUESTIONS_GENERATING : ReviewTask.QUESTIONS_READY;
        String questions = qa && !writeQuestions ? QaQuestions.STANDARD_MARKER : null;
        ReviewTask task = reviewTaskRepository.save(new ReviewTask(UUID.randomUUID(), run.getId(), step.getId(),
                HumanSteps.reviewType(step.getType()), reviewPayload, now, now.plus(settings.expireAfter()),
                questionsState, questions));
        if (writeQuestions) {
            events.publishEvent(new QaReviewOpenedEvent(task.getId()));
        }
        if (scriptReview) {
            ScriptRevision revision = scriptRevisionRepository.save(new ScriptRevision(UUID.randomUUID(), run.getId(),
                    task.getId(), 1, reviewPayload, null, now));
            task.attachRevision(revision.getId(), task.getVersion() == null ? 0L : task.getVersion());
            reviewTaskRepository.save(task);
        }
        workflowRunRepository.save(run);
        runUpdates.touched(run.getId());
        return true;
    }

    /**
     * Immediately approves a pending checkpoint step configured with {@code autoApprove: true}
     * without transitioning the run to {@code waiting_approval}, preserving script revision
     * provenance for downstream steps.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    boolean autoApprove(WorkflowRun runSnapshot, RunStep stepSnapshot, String payload, Instant now) {
        workflowRunRepository.lockById(runSnapshot.getId());
        WorkflowRun run = workflowRunRepository.findById(runSnapshot.getId()).orElse(null);
        RunStep step = runStepRepository.findById(stepSnapshot.getId()).orElse(null);
        if (run == null || step == null || run.getStatus() != RunStatus.RUNNING
                || step.getStatus() != RunStepStatus.PENDING) {
            return false;
        }
        if (reviewTaskRepository.findByRunStepId(step.getId()).isPresent()) {
            return false;
        }
        boolean scriptReview = isScriptReviewCheckpoint(run, step);
        String reviewPayload = scriptReview ? scriptFrom(payload) : payload;
        UUID revisionId = scriptReview ? UUID.randomUUID() : null;
        if (runStepRepository.completePendingApproval(step.getId(), run.getId(),
                stepOutput(scriptReview, reviewPayload, revisionId), now) != 1) {
            return false;
        }
        ReviewTask task = reviewTaskRepository.save(new ReviewTask(UUID.randomUUID(), run.getId(), step.getId(),
                HumanSteps.reviewType(step.getType()), reviewPayload, now, now.plus(settings.expireAfter()),
                null, null));
        if (scriptReview) {
            ScriptRevision revision = scriptRevisionRepository.save(new ScriptRevision(revisionId, run.getId(),
                    task.getId(), 1, reviewPayload, null, now));
            long version = task.getVersion() == null ? 0L : task.getVersion();
            task.attachRevision(revision.getId(), version);
            task.approveRevision(run.getOwnerId(), revision.getId(), version, now);
        } else {
            task.approve(run.getOwnerId(), null, now);
        }
        reviewTaskRepository.save(task);
        runUpdates.touched(run.getId());
        return true;
    }

    private boolean isScriptReviewCheckpoint(WorkflowRun run, RunStep step) {
        return AdVideoWorkflow.isAdVideo(run.getWorkflowId()) && !isKeyframeReview(step);
    }

    private boolean isKeyframeReview(RunStep step) {
        if (step == null || step.getConfig() == null || step.getConfig().isBlank()) {
            return false;
        }
        try {
            JsonNode kind = json.readTree(step.getConfig()).get("kind");
            return kind != null && "keyframe_review".equals(kind.asText());
        } catch (JsonProcessingException e) {
            return false;
        }
    }

    private String scriptFrom(String payload) {
        try {
            JsonNode script = json.readTree(payload).get("script");
            if (script == null || !script.isTextual() || script.textValue().isBlank()) {
                throw new IllegalArgumentException("generate_script result has no script");
            }
            return script.textValue();
        } catch (Exception exception) {
            throw new IllegalArgumentException("Ad Video script result is invalid", exception);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    boolean resume(ReviewTaskApprovedEvent event, Instant now) {
        ReviewTask task = reviewTaskRepository.findById(event.taskId()).orElse(null);
        if (task == null || task.getStatus() != ReviewTaskStatus.APPROVED) {
            return false;
        }
        workflowRunRepository.lockById(task.getRunId());
        WorkflowRun run = workflowRunRepository.findById(task.getRunId()).orElse(null);
        if (run == null || run.getStatus() != RunStatus.WAITING_APPROVAL) {
            return false;
        }
        RunStep step = runStepRepository.findById(task.getRunStepId()).orElse(null);
        boolean scriptReview = isScriptReviewCheckpoint(run, step);
        if (scriptReview && !Objects.equals(task.getApprovedRevisionId(), event.revisionId())) {
            return false;
        }
        if (runStepRepository.completePendingApproval(task.getRunStepId(), run.getId(),
                stepOutput(scriptReview, event.payload(), event.revisionId()), now) != 1) {
            return false;
        }
        run.resume();
        workflowRunRepository.save(run);
        runUpdates.touched(run.getId());
        return true;
    }

    /**
     * The approved Ad Video script is handed to {@code generate_speech}, whose step reads
     * the whole checkpoint output so speech provenance remains tied to the exact approved revision.
     * Every other checkpoint keeps the payload as reviewed.
     */
    private String stepOutput(boolean scriptReview, String payload, UUID revisionId) {
        if (!scriptReview) {
            return payload;
        }
        if (revisionId == null) {
            throw new IllegalArgumentException("Approved Ad Video script has no revision ID");
        }
        try {
            return json.writeValueAsString(Map.of("script", payload, "sourceRevisionId", revisionId));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Approved Ad Video script is not serializable", e);
        }
    }
}
