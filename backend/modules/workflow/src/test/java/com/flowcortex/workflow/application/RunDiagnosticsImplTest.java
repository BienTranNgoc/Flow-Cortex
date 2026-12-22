package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.PeaksView;
import com.flowcortex.workflow.api.RunLogView;
import com.flowcortex.workflow.application.WorkflowRunServiceImpl.DownloadableOutput;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class RunDiagnosticsImplTest {

    private WorkflowRunRepository runs;
    private RunStepRepository steps;
    private WorkflowRunServiceImpl runService;
    private AudioPeaksService audioPeaks;
    private RunDiagnosticsImpl diagnostics;

    private final UUID userId = UUID.randomUUID();
    private final UUID runId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        runs = mock(WorkflowRunRepository.class);
        steps = mock(RunStepRepository.class);
        runService = mock(WorkflowRunServiceImpl.class);
        audioPeaks = mock(AudioPeaksService.class);
        diagnostics = new RunDiagnosticsImpl(runs, steps, runService, audioPeaks);
    }

    @Test
    void logValidatesArgumentsLooksUpRunAndProjectsEntries() {
        assertThatThrownBy(() -> diagnostics.log(userId, runId, "invalid", 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> diagnostics.log(userId, runId, "info", 0))
                .isInstanceOf(IllegalArgumentException.class);

        when(runs.findByIdAndOwnerId(runId, userId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> diagnostics.log(userId, runId, "info", 10))
                .isInstanceOf(NotFoundException.class);

        WorkflowRun run = mock(WorkflowRun.class);
        when(run.getStatus()).thenReturn(RunStatus.COMPLETED);
        when(run.getTraceId()).thenReturn("trace-1");
        when(runs.findByIdAndOwnerId(runId, userId)).thenReturn(Optional.of(run));
        when(steps.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(List.of());

        RunLogView view = diagnostics.log(userId, runId, "info", 10);
        assertThat(view.status()).isEqualTo("completed");
        assertThat(view.traceId()).isEqualTo("trace-1");
        assertThat(view.entries()).isEmpty();
    }

    @Test
    void peaksValidatesAudioMimeAndDelegatesToAudioPeaksService() {
        UUID stepId = UUID.randomUUID();

        when(runService.downloadableOutput(userId, runId, 1, "out.bin"))
                .thenReturn(new DownloadableOutput(stepId, (short) 1, "out.bin", "b", "k", null));
        assertThatThrownBy(() -> diagnostics.peaks(userId, runId, 1, "out.bin"))
                .isInstanceOfSatisfying(LocalizedStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));

        when(runService.downloadableOutput(userId, runId, 1, "img.png"))
                .thenReturn(new DownloadableOutput(stepId, (short) 1, "img.png", "b", "k", "image/png"));
        assertThatThrownBy(() -> diagnostics.peaks(userId, runId, 1, "img.png"))
                .isInstanceOfSatisfying(LocalizedStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));

        when(runService.downloadableOutput(userId, runId, 1, "clip.mp3"))
                .thenReturn(new DownloadableOutput(stepId, (short) 1, "clip.mp3", "b", "k", "AUDIO/mpeg"));
        PeaksView expected = mock(PeaksView.class);
        when(audioPeaks.peaks(stepId, (short) 1, "clip.mp3", "b", "k")).thenReturn(expected);

        assertThat(diagnostics.peaks(userId, runId, 1, "clip.mp3")).isSameAs(expected);
    }
}
