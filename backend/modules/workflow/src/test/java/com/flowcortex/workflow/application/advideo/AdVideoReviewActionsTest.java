package com.flowcortex.workflow.application.advideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.application.HumanSteps;
import com.flowcortex.workflow.application.ReviewSettings;
import com.flowcortex.workflow.application.RunStartGuards;
import com.flowcortex.workflow.application.RunUpdates;
import com.flowcortex.workflow.application.RunViewFactsFactories;
import com.flowcortex.workflow.application.StepExecutorRegistry;
import com.flowcortex.workflow.domain.ReviewTask;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.RunStepStatus;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.ReviewTaskRepository;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import com.flowcortex.workflow.infrastructure.WorkflowStepRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class AdVideoReviewActionsTest {

    private static final Instant NOW = Instant.parse("2026-06-01T10:00:00Z");

    private WorkflowStepRepository workflowSteps;
    private WorkflowRunRepository runs;
    private RunStepRepository runSteps;
    private ReviewTaskRepository reviewTasks;
    private AdVideoPresetCatalog catalog;
    private MediaJobs mediaJobs;
    private StepExecutorRegistry registry;
    private ApplicationEventPublisher events;
    private RunUpdates runUpdates;
    private TransactionTemplate transactions;

    @BeforeEach
    void setUp() {
        workflowSteps = mock(WorkflowStepRepository.class);
        runs = mock(WorkflowRunRepository.class);
        runSteps = mock(RunStepRepository.class);
        reviewTasks = mock(ReviewTaskRepository.class);
        catalog = new AdVideoPresetCatalog(true, workflowSteps) {
            @Override
            public byte[] loadPresetImage(String category, String id) {
                return new byte[] {1, 2, 3, 4};
            }
        };
        mediaJobs = mock(MediaJobs.class);
        when(mediaJobs.isEnabled()).thenReturn(true);
        registry = new StepExecutorRegistry(mediaJobs, Clock.systemUTC());
        events = mock(ApplicationEventPublisher.class);
        runUpdates = mock(RunUpdates.class);
        transactions = new TransactionTemplate(mock(PlatformTransactionManager.class));
    }

    private AdVideoReviewActions actions(boolean enabled, boolean workflowEnabled, ReviewTaskRepository taskRepo) {
        return new AdVideoReviewActions(workflowSteps, runs, runSteps, taskRepo, catalog, mediaJobs, registry,
                events, runUpdates, transactions, new RunStartGuards(List.of()), RunViewFactsFactories.insightOff(),
                new ReviewSettings(Duration.ofHours(2), false), enabled, workflowEnabled);
    }

    @Test
    void regenerateKeyframeValidatesFeatureFlagsMediaPresetAndRunExistence() {
        UUID runId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();

        assertThatThrownBy(() -> actions(false, true, reviewTasks).regenerateKeyframe(runId, ownerId, null, null, false))
                .isInstanceOf(LocalizedStatusException.class);
        assertThatThrownBy(() -> actions(true, false, reviewTasks).regenerateKeyframe(runId, ownerId, null, null, false))
                .isInstanceOf(LocalizedStatusException.class);

        when(mediaJobs.isEnabled()).thenReturn(false);
        assertThatThrownBy(() -> actions(true, true, reviewTasks).regenerateKeyframe(runId, ownerId, null, null, false))
                .isInstanceOf(LocalizedStatusException.class);

        when(mediaJobs.isEnabled()).thenReturn(true);
        assertThatThrownBy(() -> actions(true, true, reviewTasks)
                .regenerateKeyframe(runId, ownerId, "invalid-bg", null, false))
                .isInstanceOf(LocalizedStatusException.class);

        when(runs.findByIdAndOwnerId(runId, ownerId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> actions(true, true, reviewTasks).regenerateKeyframe(runId, ownerId, null, null, false))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void regenerateKeyframeValidatesContextDefinitionsAndTaskRace() {
        UUID runId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        WorkflowRun run = new WorkflowRun(runId, AdVideoWorkflow.MC_ID, ownerId, "{}", NOW);
        run.markWaitingApproval();
        when(runs.findByIdAndOwnerId(runId, ownerId)).thenReturn(Optional.of(run));

        assertThatThrownBy(() -> actions(true, true, null).regenerateKeyframe(runId, ownerId, null, null, false))
                .isInstanceOf(ConflictException.class);

        RunStep completedCheckpoint = completed(runId, 6, HumanSteps.APPROVAL_CHECKPOINT, "{\"kind\":\"keyframe_review\"}");
        RunStep wrongKindCheckpoint = pending(runId, 6, HumanSteps.APPROVAL_CHECKPOINT, "{\"kind\":\"script\"}");
        when(runSteps.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(List.of(completedCheckpoint, wrongKindCheckpoint));
        assertThatThrownBy(() -> actions(true, true, reviewTasks).regenerateKeyframe(runId, ownerId, null, null, false))
                .isInstanceOf(ConflictException.class);

        RunStep kfCheckpoint = pending(runId, 6, HumanSteps.APPROVAL_CHECKPOINT, "{\"kind\":\"keyframe_review\"}");
        RunStep pendingKf = pending(runId, 5, "generate_keyframe", "{}");
        when(runSteps.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(List.of(pendingKf, kfCheckpoint));
        assertThatThrownBy(() -> actions(true, true, reviewTasks).regenerateKeyframe(runId, ownerId, null, null, false))
                .isInstanceOf(ConflictException.class);

        RunStep completedKf = completed(runId, 5, "generate_keyframe", "{}");
        when(runSteps.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(List.of(completedKf, kfCheckpoint));
        ReviewTask approvedTask = new ReviewTask(UUID.randomUUID(), runId, kfCheckpoint.getId(), "approval", "{}", NOW,
                NOW.plusSeconds(60), null);
        approvedTask.approve(ownerId, "{}", NOW);
        when(reviewTasks.findByRunStepId(kfCheckpoint.getId())).thenReturn(Optional.of(approvedTask));
        assertThatThrownBy(() -> actions(true, true, reviewTasks).regenerateKeyframe(runId, ownerId, null, null, false))
                .isInstanceOf(ConflictException.class);

        ReviewTask pendingTask = new ReviewTask(UUID.randomUUID(), runId, kfCheckpoint.getId(), "approval", "{}", NOW,
                NOW.plusSeconds(60), null);
        when(reviewTasks.findByRunStepId(kfCheckpoint.getId())).thenReturn(Optional.of(pendingTask));
        when(workflowSteps.findByWorkflowIdOrderByStepOrderAsc(AdVideoWorkflow.MC_ID)).thenReturn(List.of());
        assertThatThrownBy(() -> actions(true, true, reviewTasks).regenerateKeyframe(runId, ownerId, null, null, false))
                .isInstanceOf(ConflictException.class);

        WorkflowStep kfDef = new WorkflowStep(UUID.randomUUID(), AdVideoWorkflow.MC_ID, (short) 5,
                "kf", "generate_keyframe", null);
        when(workflowSteps.findByWorkflowIdOrderByStepOrderAsc(AdVideoWorkflow.MC_ID)).thenReturn(List.of(kfDef));
        when(runs.findByIdAndOwnerId(runId, ownerId)).thenReturn(Optional.of(run), Optional.empty());
        assertThatThrownBy(() -> actions(true, true, reviewTasks).regenerateKeyframe(runId, ownerId, null, null, false))
                .isInstanceOf(NotFoundException.class);

        ReviewTask racedTask = new ReviewTask(UUID.randomUUID(), runId, kfCheckpoint.getId(), "approval", "{}", NOW,
                NOW.plusSeconds(60), null);
        when(runs.findByIdAndOwnerId(runId, ownerId)).thenReturn(Optional.of(run));
        when(reviewTasks.findByRunStepId(kfCheckpoint.getId())).thenReturn(Optional.of(pendingTask), Optional.of(racedTask));
        assertThatThrownBy(() -> actions(true, true, reviewTasks).regenerateKeyframe(runId, ownerId, null, null, false))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void regenerateKeyframeWithoutBackgroundKeepsExistingBindingsAndSkipsNonMatchingDownstreamSteps() {
        UUID runId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        WorkflowRun run = new WorkflowRun(runId, AdVideoWorkflow.MC_ID, ownerId, "{}", NOW);
        run.markWaitingApproval();
        RunStep completedKf = completed(runId, 5, "generate_keyframe", "{}");
        RunStep kfCheckpoint = pending(runId, 6, HumanSteps.APPROVAL_CHECKPOINT, "{\"kind\":\"keyframe_review\"}");
        RunStep videoNoInput = new RunStep(UUID.randomUUID(), runId, (short) 7, "generate_video", null, "{}", null);
        ReviewTask pendingTask = new ReviewTask(UUID.randomUUID(), runId, kfCheckpoint.getId(), "approval", "{}", NOW,
                NOW.plusSeconds(60), null);
        WorkflowStep kfDef = new WorkflowStep(UUID.randomUUID(), AdVideoWorkflow.MC_ID, (short) 5,
                "kf", "generate_keyframe", null);

        when(runs.findByIdAndOwnerId(runId, ownerId)).thenReturn(Optional.of(run));
        when(runSteps.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(List.of(completedKf, kfCheckpoint, videoNoInput));
        when(reviewTasks.findByRunStepId(kfCheckpoint.getId())).thenReturn(Optional.of(pendingTask));
        when(workflowSteps.findByWorkflowIdOrderByStepOrderAsc(AdVideoWorkflow.MC_ID)).thenReturn(List.of(kfDef));
        when(mediaJobs.boundRunInputs(runId)).thenReturn(List.of(
                new MediaAssetInput(UUID.randomUUID(), new MediaJobInput("mc", "media", "runs/r/mc"))));

        actions(true, true, reviewTasks).regenerateKeyframe(runId, ownerId, null, "Brighter", false);

        verify(mediaJobs, never()).replaceRunInputBinding(any(), any(), any(), any(Long.class));
        assertThat(videoNoInput.getInput()).isNull();
        assertThat(run.getStatus()).isEqualTo(RunStatus.RUNNING);
    }

    @Test
    void regenerateKeyframeWithBackgroundSkipsVideoStepWithoutInput() {
        UUID runId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        WorkflowRun run = new WorkflowRun(runId, AdVideoWorkflow.MC_ID, ownerId, "{}", NOW);
        run.markWaitingApproval();
        RunStep completedKf = completed(runId, 5, "generate_keyframe", "{}");
        RunStep kfCheckpoint = pending(runId, 6, HumanSteps.APPROVAL_CHECKPOINT, "{\"kind\":\"keyframe_review\"}");
        RunStep videoNoInput = new RunStep(UUID.randomUUID(), runId, (short) 7, "generate_video", null, "{}", null);
        RunStep renderPending = new RunStep(UUID.randomUUID(), runId, (short) 8, "render_video", "[]", "{}", null);
        ReviewTask pendingTask = new ReviewTask(UUID.randomUUID(), runId, kfCheckpoint.getId(), "approval", "{}", NOW,
                NOW.plusSeconds(60), null);
        WorkflowStep kfDef = new WorkflowStep(UUID.randomUUID(), AdVideoWorkflow.MC_ID, (short) 5,
                "kf", "generate_keyframe", null);
        MediaJobInput newBg = new MediaJobInput("background", "media", "runs/r/bg2");

        when(runs.findByIdAndOwnerId(runId, ownerId)).thenReturn(Optional.of(run));
        when(runSteps.findByRunIdOrderByStepOrderAsc(runId))
                .thenReturn(List.of(completedKf, kfCheckpoint, videoNoInput, renderPending));
        when(reviewTasks.findByRunStepId(kfCheckpoint.getId())).thenReturn(Optional.of(pendingTask));
        when(workflowSteps.findByWorkflowIdOrderByStepOrderAsc(AdVideoWorkflow.MC_ID)).thenReturn(List.of(kfDef));
        when(mediaJobs.putRunInputImageObject(runId, "background", 2, new byte[] {1, 2, 3, 4})).thenReturn(newBg);
        when(mediaJobs.boundRunInputs(runId)).thenReturn(List.of());

        actions(true, true, reviewTasks).regenerateKeyframe(runId, ownerId, "bg-warm-wood", null, false);

        assertThat(videoNoInput.getInput()).isNull();
        assertThat(renderPending.getInput()).isEqualTo("[]");
    }

    @Test
    void reopenScriptReviewEnforcesAllGuardsAndSupportsMcProviderFailure() {
        UUID runId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();

        assertThatThrownBy(() -> actions(false, true, reviewTasks).reopenScriptReview(runId, ownerId))
                .isInstanceOf(LocalizedStatusException.class);
        assertThatThrownBy(() -> actions(true, false, reviewTasks).reopenScriptReview(runId, ownerId))
                .isInstanceOf(LocalizedStatusException.class);

        when(runs.findByIdAndOwnerId(runId, ownerId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> actions(true, true, reviewTasks).reopenScriptReview(runId, ownerId))
                .isInstanceOf(NotFoundException.class);

        WorkflowRun otherWf = new WorkflowRun(runId, UUID.randomUUID(), ownerId, "{}", NOW);
        when(runs.findByIdAndOwnerId(runId, ownerId)).thenReturn(Optional.of(otherWf));
        assertThatThrownBy(() -> actions(true, true, reviewTasks).reopenScriptReview(runId, ownerId))
                .isInstanceOf(LocalizedStatusException.class);

        WorkflowRun running = new WorkflowRun(runId, AdVideoWorkflow.MC_ID, ownerId, "{}", NOW);
        when(runs.findByIdAndOwnerId(runId, ownerId)).thenReturn(Optional.of(running));
        assertThatThrownBy(() -> actions(true, true, reviewTasks).reopenScriptReview(runId, ownerId))
                .isInstanceOf(ConflictException.class);

        WorkflowRun errored = new WorkflowRun(runId, AdVideoWorkflow.MC_ID, ownerId, "{}", NOW);
        errored.markError("failed", NOW);
        when(runs.findByIdAndOwnerId(runId, ownerId)).thenReturn(Optional.of(errored));

        when(runSteps.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(List.of(completed(runId, 3, "generate_speech", "{}")));
        assertThatThrownBy(() -> actions(true, true, reviewTasks).reopenScriptReview(runId, ownerId))
                .isInstanceOf(ConflictException.class);

        RunStep speechBadCode = erroredStep(runId, 3, "generate_speech", "other_code");
        when(runSteps.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(List.of(speechBadCode));
        assertThatThrownBy(() -> actions(true, true, reviewTasks).reopenScriptReview(runId, ownerId))
                .isInstanceOf(ConflictException.class);

        RunStep speechProviderErr = erroredStep(runId, 3, "generate_speech", "provider_request_failed");
        for (String expensive : List.of("generate_keyframe", "generate_video", "lipsync_video")) {
            when(runSteps.findByRunIdOrderByStepOrderAsc(runId))
                    .thenReturn(List.of(speechProviderErr, completed(runId, 5, expensive, "{}")));
            assertThatThrownBy(() -> actions(true, true, reviewTasks).reopenScriptReview(runId, ownerId))
                    .isInstanceOf(ConflictException.class);
        }

        when(runSteps.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(List.of(speechProviderErr));
        assertThatThrownBy(() -> actions(true, true, reviewTasks).reopenScriptReview(runId, ownerId))
                .isInstanceOf(ConflictException.class);

        RunStep script = completed(runId, 1, "generate_script", "{}");
        RunStep checkpoint = completed(runId, 2, HumanSteps.APPROVAL_CHECKPOINT, "{}");
        RunStep pendingLater = pending(runId, 4, "generate_storyboard", "{}");
        ReviewTask pendingTask = new ReviewTask(UUID.randomUUID(), runId, checkpoint.getId(), "approval", "{}", NOW,
                NOW.plusSeconds(60), null);
        when(runSteps.findByRunIdOrderByStepOrderAsc(runId))
                .thenReturn(List.of(script, checkpoint, speechProviderErr, pendingLater));
        when(reviewTasks.findByRunStepId(checkpoint.getId())).thenReturn(Optional.of(pendingTask));
        assertThatThrownBy(() -> actions(true, true, reviewTasks).reopenScriptReview(runId, ownerId))
                .isInstanceOf(ConflictException.class);

        pendingTask.approve(ownerId, "{}", NOW);
        actions(true, true, reviewTasks).reopenScriptReview(runId, ownerId);

        assertThat(errored.getStatus()).isEqualTo(RunStatus.WAITING_APPROVAL);
        assertThat(speechProviderErr.getConfig()).contains("\"templateId\":\"mc-v1\"");
    }

    @Test
    void reopenScriptReviewGivesTheStoryboardStepItsProductImagesBack() throws Exception {
        UUID runId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        ObjectMapper mapper = new ObjectMapper();
        List<MediaJobInput> images = List.of(
                new MediaJobInput("image_1", "media", "runs/" + runId + "/image_1"),
                new MediaJobInput("image_2", "media", "runs/" + runId + "/image_2"));
        String imageList = mapper.writeValueAsString(images);
        String resolvedScript = "{\"hook\":\"Hello\",\"voiceover\":\"A cup\"}";
        WorkflowRun run = new WorkflowRun(runId, AdVideoWorkflow.ID, ownerId, "{}", NOW);
        run.markError("speech too long", NOW);
        RunStep script = completed(runId, 1, "generate_script", "{}");
        RunStep checkpoint = completed(runId, 2, HumanSteps.APPROVAL_CHECKPOINT, "{}");
        RunStep storyboard = pending(runId, 3, "generate_storyboard", "{\"referenceImages\":\"all\"}");
        storyboard.markRunning(NOW);
        storyboard.markCompleted(resolvedScript, "{}", NOW);
        RunStep speech = pending(runId, 4, "generate_speech", "{}");
        speech.markRunning(NOW);
        speech.markError(resolvedScript, "speech_too_long", "too long", NOW);
        RunStep video = new RunStep(UUID.randomUUID(), runId, (short) 5, "generate_video", imageList, "{}", null);
        ReviewTask task = new ReviewTask(UUID.randomUUID(), runId, checkpoint.getId(), "approval", "{}", NOW,
                NOW.plusSeconds(60), null);
        task.approve(ownerId, "{}", NOW);
        when(runs.findByIdAndOwnerId(runId, ownerId)).thenReturn(Optional.of(run));
        when(runSteps.findByRunIdOrderByStepOrderAsc(runId))
                .thenReturn(List.of(script, checkpoint, storyboard, speech, video));
        when(reviewTasks.findByRunStepId(checkpoint.getId())).thenReturn(Optional.of(task));
        when(mediaJobs.boundRunInputs(runId)).thenReturn(images.stream()
                .map(image -> new MediaAssetInput(UUID.randomUUID(), image)).toList());

        actions(true, true, reviewTasks).reopenScriptReview(runId, ownerId);

        assertThat(storyboard.getStatus()).isEqualTo(RunStepStatus.PENDING);
        assertThat(storyboard.getAttempt()).isEqualTo((short) 2);
        assertThat(mapper.readTree(storyboard.getInput())).isEqualTo(mapper.readTree(imageList));
        assertThat(speech.getStatus()).isEqualTo(RunStepStatus.PENDING);
        assertThat(speech.getInput()).isEqualTo(resolvedScript);
        assertThat(video.getStatus()).isEqualTo(RunStepStatus.PENDING);
        assertThat(video.getInput()).isEqualTo(imageList);
    }

    private static RunStep pending(UUID runId, int order, String type, String config) {
        return new RunStep(UUID.randomUUID(), runId, (short) order, type, null, config, null);
    }

    private static RunStep completed(UUID runId, int order, String type, String config) {
        RunStep s = pending(runId, order, type, config);
        s.markRunning(NOW);
        s.markCompleted(null, "{}", NOW);
        return s;
    }

    private static RunStep erroredStep(UUID runId, int order, String type, String errorCode) {
        RunStep s = pending(runId, order, type, "{}");
        s.markRunning(NOW);
        s.markError(null, errorCode, "err", NOW);
        return s;
    }
}
