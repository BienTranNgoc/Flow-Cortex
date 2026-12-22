package com.flowcortex.workflow.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.UploadGrant;
import com.flowcortex.media.api.UploadPurpose;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.workflow.api.EditableFieldView;
import com.flowcortex.workflow.api.PeaksView;
import com.flowcortex.workflow.api.ReviewTaskService;
import com.flowcortex.workflow.api.ReviewTaskView;
import com.flowcortex.workflow.api.RunDiagnostics;
import com.flowcortex.workflow.api.RunFeedbackView;
import com.flowcortex.workflow.api.RunHistoryService;
import com.flowcortex.workflow.api.RunInputView;
import com.flowcortex.workflow.api.RunInsightView;
import com.flowcortex.workflow.api.RunLogEntry;
import com.flowcortex.workflow.api.RunLogSummary;
import com.flowcortex.workflow.api.RunLogView;
import com.flowcortex.workflow.api.RunOutputUrlView;
import com.flowcortex.workflow.api.RunStepChildView;
import com.flowcortex.workflow.api.RunStepCredits;
import com.flowcortex.workflow.api.RunStepFailure;
import com.flowcortex.workflow.api.RunStepOutputView;
import com.flowcortex.workflow.api.RunStepView;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.ScriptRevisionView;
import com.flowcortex.workflow.api.StepEditView;
import com.flowcortex.workflow.api.WorkflowRunService;
import com.flowcortex.workflow.api.runhistory.RunExport;
import com.flowcortex.workflow.api.runhistory.RunHistoryFilter;
import com.flowcortex.workflow.api.runhistory.RunHistoryItem;
import com.flowcortex.workflow.api.runhistory.RunHistoryPatch;
import com.flowcortex.workflow.api.runhistory.RunHistoryRequestException;
import com.flowcortex.workflow.api.runhistory.RunTrayView;
import com.flowcortex.workflow.api.runhistory.TopWorkflowView;
import com.flowcortex.workflow.api.runhistory.UsageDay;
import com.flowcortex.workflow.api.runhistory.UsageSummaryView;
import com.flowcortex.workflow.api.runhistory.WorkflowOption;
import com.flowcortex.workflow.application.IterateRegeneration;
import com.flowcortex.workflow.application.RunCancellation;
import com.flowcortex.workflow.application.RunFeedbacks;
import com.flowcortex.workflow.application.RunResumption;
import com.flowcortex.workflow.application.RunStepEdits;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class RunsAndReviewControllersTest {

    private final UUID userId = UUID.randomUUID();
    private final UUID wfId = UUID.randomUUID();
    private final UUID runId = UUID.randomUUID();
    private final UUID stepId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-12-01T10:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private final Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(userId.toString()).build();

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CreditAccounts credits = mock(CreditAccounts.class);

    @BeforeEach
    void setUp() {
        when(users.require(jwt)).thenReturn(userId);
    }

    private RunView richRunView() {
        RunStepOutputView out = new RunStepOutputView("clip.mp4", "video/mp4", 1024);
        RunStepChildView child = new RunStepChildView(UUID.randomUUID(), 0, "completed", "ok", null, null, 1,
                now, now, List.of(out));
        EditableFieldView editable = new EditableFieldView("/text", "Text", 0, "orig", "edited");
        RunStepView stepErr = new RunStepView(stepId, 1, "llm", "error", "in", "out", "boom", now, now,
                100, 1, "TIMEOUT", 1, now, List.of(out), "inline", List.of(child),
                new RunStepFailure("timeout", "provider", true, "retry"), true, List.of(editable), "edited", now,
                BigDecimal.TEN, 2);
        RunStepView stepOk = new RunStepView(UUID.randomUUID(), 2, "llm", "completed", "in", "out", null, now, now,
                100, 1, null, 1, now, List.of(), "inline");
        return new RunView(runId, wfId, userId, "completed", "in", null, now, now, List.of(stepErr, stepOk),
                new RunFeedbackView("up", null, "great", now),
                new RunInsightView("Good", List.of("h1")), false);
    }

    @Test
    void runsControllerCoversAllRoutesAndResponses() {
        WorkflowRunService runService = mock(WorkflowRunService.class);
        RunCancellation cancellation = mock(RunCancellation.class);
        RunResumption resumption = mock(RunResumption.class);
        IterateRegeneration regen = mock(IterateRegeneration.class);
        RunsController controller = new RunsController(runService, cancellation, resumption, regen, users, credits,
                mock(RunStepCredits.class));

        RunView rich = richRunView();
        when(credits.enabled()).thenReturn(true);
        when(credits.chargedForRun(runId)).thenReturn(15L);
        when(runService.getRun(userId, runId)).thenReturn(rich);

        RunResponse resp = controller.getRun(jwt, runId).getBody();
        assertThat(resp.chargedCredits()).isEqualTo(15L);
        assertThat(resp.steps()).hasSize(2);
        assertThat(resp.feedback().verdict()).isEqualTo("up");
        assertThat(resp.insight().headline()).isEqualTo("Good");

        when(cancellation.cancelRun(userId, runId)).thenReturn(rich);
        assertThat(controller.cancelRun(jwt, runId).getBody().id()).isEqualTo(runId);

        when(resumption.retryStep(userId, runId, stepId, false)).thenReturn(rich);
        assertThat(controller.retryRunStep(jwt, runId, stepId, null).getStatusCode()).isEqualTo(HttpStatus.OK);
        when(resumption.retryStep(userId, runId, stepId, true)).thenReturn(rich);
        assertThat(controller.retryRunStep(jwt, runId, stepId, new StepResumeRequest(true)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(controller.retryRunStep(jwt, runId, stepId, new StepResumeRequest(false)).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        when(resumption.resetStep(userId, runId, stepId)).thenReturn(rich);
        assertThat(controller.resetRunStep(jwt, runId, stepId).getStatusCode()).isEqualTo(HttpStatus.OK);

        when(resumption.executeStep(userId, runId, stepId, false)).thenReturn(rich);
        assertThat(controller.executeRunStep(jwt, runId, stepId, null).getStatusCode()).isEqualTo(HttpStatus.OK);
        when(resumption.executeStep(userId, runId, stepId, true)).thenReturn(rich);
        assertThat(controller.executeRunStep(jwt, runId, stepId, new StepResumeRequest(true)).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        when(regen.regenerate(userId, runId, stepId, 0)).thenReturn(rich);
        assertThat(controller.regenerateChild(jwt, runId, stepId, 0).getStatusCode()).isEqualTo(HttpStatus.OK);

        when(resumption.retryRun(userId, runId, null, false, false)).thenReturn(rich);
        assertThat(controller.retryRun(jwt, runId, null).getStatusCode()).isEqualTo(HttpStatus.OK);
        when(resumption.retryRun(userId, runId, 2, true, false)).thenReturn(rich);
        assertThat(controller.retryRun(jwt, runId, new RetryRunRequest(2, true, null)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        when(resumption.retryRun(userId, runId, 1, false, true)).thenReturn(rich);
        assertThat(controller.retryRun(jwt, runId, new RetryRunRequest(1, false, true)).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        RunInputView inputView = new RunInputView("img", "image", "image/png", "https://secret/1", now);
        when(runService.getRunInputs(userId, runId)).thenReturn(List.of(inputView));
        List<RunInputResponse> inputs = controller.getRunInputs(jwt, runId).getBody();
        assertThat(inputs).hasSize(1);
        assertThat(inputs.get(0).toString()).contains("<redacted>").doesNotContain("secret");

        RunOutputUrlView urlView = new RunOutputUrlView("https://secret/2", now);
        when(runService.getOutputUrl(userId, runId, 1, "clip.mp4")).thenReturn(urlView);
        OutputUrlResponse outUrl = controller.getOutputUrl(jwt, runId, 1, "clip.mp4").getBody();
        assertThat(outUrl.toString()).contains("<redacted>").doesNotContain("secret");

        UUID u1 = UUID.randomUUID();
        StartRunRequest ambiguous = new StartRunRequest("in", u1, List.of(u1), null, null, null);
        assertThat(ambiguous.isUploadSelectionUnambiguous()).isFalse();
        assertThat(ambiguous.isUploadOrderDistinct()).isTrue();
        StartRunRequest dup = new StartRunRequest("in", null, List.of(u1, u1), null, null, null);
        assertThat(dup.isUploadSelectionUnambiguous()).isTrue();
        assertThat(dup.isUploadOrderDistinct()).isFalse();
    }

    @Test
    void runHistoryControllerCoversAllRoutesAndValidation() {
        RunHistoryService history = mock(RunHistoryService.class);
        RunHistoryController controller = new RunHistoryController(history, users, clock);

        RunHistoryItem item = new RunHistoryItem(runId, wfId, "WF", "My run", "completed", true,
                now, now.plusSeconds(10), 10L, 5L, null);
        when(history.list(eq(userId), any(RunHistoryFilter.class), eq(0), eq(20)))
                .thenReturn(new PageView<>(List.of(item), 0, 20, 1));
        assertThat(controller.list(jwt, 0, 20, "completed", wfId, now, now.plusSeconds(5), true).getBody().items())
                .hasSize(1);
        assertThat(controller.list(jwt, 0, 20, null, null, null, now, false).getBody().items()).hasSize(1);
        assertThat(controller.list(jwt, 0, 20, null, null, now, null, false).getBody().items()).hasSize(1);

        assertThatThrownBy(() -> controller.list(jwt, 0, 20, "bogus", null, null, null, false))
                .isInstanceOf(RunHistoryRequestException.class);
        assertThatThrownBy(() -> controller.list(jwt, 0, 20, null, null, now, now, false))
                .isInstanceOf(RunHistoryRequestException.class);

        when(history.workflows(userId)).thenReturn(List.of(new WorkflowOption(wfId, "WF")));
        assertThat(controller.workflows(jwt).getBody()).hasSize(1);

        when(history.export(eq(userId), any(RunHistoryFilter.class))).thenReturn(new RunExport(List.of(item), 1));
        ResponseEntity<byte[]> exported = controller.export(jwt, "completed", wfId, null, null, false);
        assertThat(new String(exported.getBody(), StandardCharsets.UTF_8)).contains("My run");

        LocalDate day = LocalDate.of(2026, 12, 1);
        UsageSummaryView summary = new UsageSummaryView(30, day, day, 5, 4, 1, 20.0, 10L, 90L,
                List.of(new UsageDay(day, 5, 1, 10L)),
                List.of(new TopWorkflowView(wfId, "WF", 5, 10L, 2.0)));
        when(history.usageSummary(userId, 30, 10)).thenReturn(summary);
        assertThat(controller.usageSummary(jwt, "30", "10").getBody().series()).hasSize(1);

        when(history.usageSummary(userId, Integer.MAX_VALUE, Integer.MIN_VALUE)).thenReturn(summary);
        assertThat(controller.usageSummary(jwt, "99999999999999999", "-99999999999999999").getStatusCode())
                .isEqualTo(HttpStatus.OK);

        assertThatThrownBy(() -> controller.usageSummary(jwt, "abc", "10"))
                .isInstanceOf(RunHistoryRequestException.class);

        when(history.tray(userId)).thenReturn(new RunTrayView(List.of(item), List.of(item)));
        assertThat(controller.tray(jwt).getBody().active()).hasSize(1);

        UpdateRunRequest emptyReq = new UpdateRunRequest();
        assertThatThrownBy(() -> controller.update(jwt, runId, emptyReq))
                .isInstanceOf(RunHistoryRequestException.class);

        UpdateRunRequest patchReq = new UpdateRunRequest();
        patchReq.setTitle("Renamed");
        patchReq.setFavorite(true);
        when(history.update(eq(userId), eq(runId), eq(new RunHistoryPatch(true, "Renamed", true)))).thenReturn(item);
        assertThat(controller.update(jwt, runId, patchReq).getBody().id()).isEqualTo(runId);

        assertThat(controller.delete(jwt, runId).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(history).delete(userId, runId);
    }

    @Test
    void diagnosticsFeedbackStepEditsReviewTasksAndUploadsControllers() {
        RunDiagnostics diagnostics = mock(RunDiagnostics.class);
        RunDiagnosticsController diagController = new RunDiagnosticsController(diagnostics, users);
        RunLogView logView = new RunLogView("error", "trace-1", 1,
                List.of(new RunLogEntry(1, "llm", "error", "error", "boom", "ERR", 1, 1, now, now, 100L)),
                new RunLogSummary(1, 0, "boom"));
        when(diagnostics.log(userId, runId, "all", 50)).thenReturn(logView);
        assertThat(diagController.getLog(jwt, runId, "all", 50).getBody().entries()).hasSize(1);

        assertThatThrownBy(() -> diagController.getLog(jwt, runId, "trace", 50))
                .isInstanceOf(LocalizedStatusException.class);
        assertThatThrownBy(() -> diagController.getLog(jwt, runId, "all", 0))
                .isInstanceOf(LocalizedStatusException.class);
        assertThatThrownBy(() -> diagController.getLog(jwt, runId, "all", 501))
                .isInstanceOf(LocalizedStatusException.class);

        when(diagnostics.peaks(userId, runId, 1, "audio.mp3")).thenReturn(new PeaksView(List.of(0.1, 0.9)));
        assertThat(diagController.getPeaks(jwt, runId, 1, "audio.mp3").getBody().peaks()).containsExactly(0.1, 0.9);

        RunFeedbacks feedbacks = mock(RunFeedbacks.class);
        RunFeedbackController fbController = new RunFeedbackController(feedbacks, users);
        when(feedbacks.record(userId, runId, "down", "low_quality", "blurry"))
                .thenReturn(new RunFeedbackView("down", "low_quality", "blurry", now));
        assertThat(fbController.put(jwt, runId, new RunFeedbackRequest("down", "low_quality", "blurry"))
                .getBody().issue()).isEqualTo("low_quality");

        RunStepEdits stepEdits = mock(RunStepEdits.class);
        RunStepEditsController editsController = new RunStepEditsController(stepEdits, users);
        StepEditView editView = new StepEditView(runId, stepId, "{}",
                List.of(new EditableFieldView("/a", "A", 0, "old", "new")), BigDecimal.ONE, now, 2);
        EditStepOutputRequest editReq = new EditStepOutputRequest(
                List.of(new EditStepOutputRequest.FieldEditRequest("/a", "new")), 1);
        when(stepEdits.edit(eq(userId), eq(runId), eq(stepId), any(), eq(1))).thenReturn(editView);
        assertThat(editsController.edit(jwt, runId, stepId, editReq).getBody().revision()).isEqualTo(2);
        when(stepEdits.undo(userId, runId, stepId)).thenReturn(editView);
        assertThat(editsController.undo(jwt, runId, stepId).getBody().fields()).hasSize(1);
        when(stepEdits.discard(userId, runId, stepId)).thenReturn(editView);
        assertThat(editsController.discard(jwt, runId, stepId).getBody().runId()).isEqualTo(runId);

        ReviewTaskService reviewTasks = mock(ReviewTaskService.class);
        ReviewTasksController reviewController = new ReviewTasksController(reviewTasks, users);
        UUID taskId = UUID.randomUUID();
        UUID revId = UUID.randomUUID();
        ReviewTaskView taskWithQuestions = new ReviewTaskView(taskId, runId, stepId, "qa", "pending", "orig", null,
                null, null, now, 1L, revId, null, now, List.of(),
                List.of(new ReviewTaskView.Question("q1", "single", "Pick?", List.of("A", "B"))),
                "ready", Map.of());
        ReviewTaskView taskNoQuestions = new ReviewTaskView(taskId, runId, stepId, "script", "approved", "orig", "rev",
                userId, now, now, 2L, revId, revId, now, List.of(), null, null, null);

        when(reviewTasks.getTasksByRunId(runId, userId, Locale.ENGLISH))
                .thenReturn(List.of(taskWithQuestions, taskNoQuestions));
        assertThat(reviewController.getReviewTasks(runId, Locale.ENGLISH, jwt).getBody()).hasSize(2);

        when(reviewTasks.approveTask(taskId, userId, null, null, null, null, null, Locale.ENGLISH))
                .thenReturn(taskNoQuestions);
        assertThat(reviewController.approveTask(taskId, null, null, Locale.ENGLISH, jwt).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        when(reviewTasks.approveTask(taskId, userId, "rev", revId, 1L, 0, "k1", Locale.ENGLISH))
                .thenReturn(taskNoQuestions);
        assertThat(reviewController.approveTask(taskId, new ApproveReviewTaskRequest("rev", revId, 1L, 0),
                "k1", Locale.ENGLISH, jwt).getStatusCode()).isEqualTo(HttpStatus.OK);

        when(reviewTasks.answerTask(taskId, userId, Map.of("q1", "A"), null, Locale.ENGLISH))
                .thenReturn(taskWithQuestions);
        assertThat(reviewController.answerTask(taskId, new AnswerReviewTaskRequest(Map.of("q1", "A")),
                null, Locale.ENGLISH, jwt).getStatusCode()).isEqualTo(HttpStatus.OK);

        ScriptRevisionView revView = new ScriptRevisionView(revId, runId, taskId, 1, "script", userId, now, 2L);
        when(reviewTasks.saveRevision(taskId, userId, "script", 1L)).thenReturn(revView);
        assertThat(reviewController.saveRevision(taskId, new CreateScriptRevisionRequest("script", 1L), jwt)
                .getBody().revisionNumber()).isEqualTo(1);
        when(reviewTasks.getRevisions(taskId, userId)).thenReturn(List.of(revView));
        assertThat(reviewController.getRevisions(taskId, jwt).getBody()).hasSize(1);

        when(reviewTasks.rejectTask(taskId, userId, "k2", Locale.ENGLISH)).thenReturn(taskNoQuestions);
        assertThat(reviewController.rejectTask(taskId, "k2", Locale.ENGLISH, jwt).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        MediaJobs mediaJobs = mock(MediaJobs.class);
        UploadsController uploadsController = new UploadsController(mediaJobs, users);
        when(mediaJobs.isEnabled()).thenReturn(false);
        assertThatThrownBy(() -> uploadsController.requestUpload(jwt, new UploadsController.UploadRequest("a.png", 10L)))
                .isInstanceOf(LocalizedStatusException.class);

        when(mediaJobs.isEnabled()).thenReturn(true);
        UploadGrant grant = new UploadGrant(UUID.randomUUID(), "https://put.example", "PUT",
                Map.of("Content-Type", "image/png"), now, 1024L);
        when(mediaJobs.prepareUpload(UploadPurpose.RUN_INPUT, userId, "a.png", 10L)).thenReturn(grant);
        assertThat(uploadsController.requestUpload(jwt, new UploadsController.UploadRequest("a.png", 10L))
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }
}
