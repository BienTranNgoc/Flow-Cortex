package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.RunFeedbackView;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RunFeedbacksTest {

    private static final Instant NOW = Instant.parse("2026-08-10T10:00:00Z");

    private WorkflowRunRepository runRepository;
    private RunUpdates runUpdates;
    private RunFeedbacks feedbacks;
    private UUID caller;
    private UUID runId;
    private WorkflowRun run;

    @BeforeEach
    void setUp() {
        runRepository = mock(WorkflowRunRepository.class);
        runUpdates = mock(RunUpdates.class);
        feedbacks = new RunFeedbacks(runRepository, runUpdates, Clock.fixed(NOW, ZoneOffset.UTC));
        caller = UUID.randomUUID();
        runId = UUID.randomUUID();
        run = new WorkflowRun(runId, UUID.randomUUID(), caller, "in", NOW);
        when(runRepository.findByIdAndOwnerId(runId, caller)).thenReturn(Optional.of(run));
    }

    @Test
    void recordsThumbsUpAndThumbsDownFeedback() {
        RunFeedbackView down = feedbacks.record(caller, runId, "down", "low_quality", "Needs better phrasing");
        assertThat(down.verdict()).isEqualTo("down");
        assertThat(down.issue()).isEqualTo("low_quality");
        assertThat(down.detail()).isEqualTo("Needs better phrasing");
        assertThat(down.updatedAt()).isEqualTo(NOW);
        verify(runUpdates).touched(runId);

        RunFeedbackView up = feedbacks.record(caller, runId, "up", null, "   ");
        assertThat(up.verdict()).isEqualTo("up");
        assertThat(up.issue()).isNull();
        assertThat(up.detail()).isNull();
    }

    @Test
    void throwsNotFoundWhenRunMissing() {
        when(runRepository.findByIdAndOwnerId(runId, caller)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> feedbacks.record(caller, runId, "up", null, null))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void mapsVerdictIssueAndDetailRefusalsToRequestException() {
        assertThatThrownBy(() -> feedbacks.record(caller, runId, "maybe", null, null))
                .isInstanceOf(RunFeedbackRequestException.class)
                .satisfies(ex -> {
                    RunFeedbackRequestException req = (RunFeedbackRequestException) ex;
                    assertThat(req.field()).isEqualTo("verdict");
                    assertThat(req.detail().code()).isEqualTo("workflow.run.feedback.verdictInvalid");
                });

        assertThatThrownBy(() -> feedbacks.record(caller, runId, "down", "unknown_issue", null))
                .isInstanceOf(RunFeedbackRequestException.class)
                .satisfies(ex -> {
                    RunFeedbackRequestException req = (RunFeedbackRequestException) ex;
                    assertThat(req.field()).isEqualTo("issue");
                    assertThat(req.detail().code()).isEqualTo("workflow.run.feedback.issueInvalid");
                });

        assertThatThrownBy(() -> feedbacks.record(caller, runId, "up", null, "x".repeat(1001)))
                .isInstanceOf(RunFeedbackRequestException.class)
                .satisfies(ex -> {
                    RunFeedbackRequestException req = (RunFeedbackRequestException) ex;
                    assertThat(req.field()).isEqualTo("detail");
                    assertThat(req.detail().code()).isEqualTo("workflow.run.feedback.detailTooLong");
                });

        assertThatThrownBy(() -> feedbacks.record(caller, runId, "up", null, "bad\u0000char"))
                .isInstanceOf(RunFeedbackRequestException.class)
                .satisfies(ex -> {
                    RunFeedbackRequestException req = (RunFeedbackRequestException) ex;
                    assertThat(req.field()).isEqualTo("detail");
                    assertThat(req.detail().code()).isEqualTo("workflow.run.feedback.detailInvalid");
                });
    }
}
