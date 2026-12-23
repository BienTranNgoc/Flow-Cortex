package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.application.VideoPassports.OwnerPassport;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.RunStepStatus;
import com.flowcortex.workflow.domain.VideoPassport;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.VideoPassportRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** What needs no database: the link for each configured address, a store that is down, a malformed code. */
class VideoPassportsTest {

    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID RUN = UUID.randomUUID();
    private static final String CODE = "AbC-_9xYz0123456789abc";

    private final WorkflowRunRepository runs = mock(WorkflowRunRepository.class);
    private final RunStepRepository steps = mock(RunStepRepository.class);
    private final VideoPassportRepository passports = mock(VideoPassportRepository.class);
    private final MediaJobs mediaJobs = mock(MediaJobs.class);

    private VideoPassports service(String publicUrl) {
        return new VideoPassports(runs, steps, passports, mediaJobs, Clock.systemUTC(), publicUrl);
    }

    private WorkflowRun givenRun() {
        WorkflowRun run = new WorkflowRun(RUN, UUID.randomUUID(), OWNER, "clip.mp4", Instant.now());
        when(runs.findByIdAndOwnerId(RUN, OWNER)).thenReturn(Optional.of(run));
        return run;
    }

    @Test
    void theLinkAndTheCodeFollowTheConfiguredAddressAndAreAbsentWithoutOne() throws Exception {
        givenRun();
        when(passports.findByRunId(RUN)).thenReturn(Optional.of(new VideoPassport(UUID.randomUUID(), RUN, CODE, "{}",
                "ab".repeat(32), 3, false, Instant.now())));

        OwnerPassport tunnel = service("https://demo.example.com/").get(OWNER, RUN);
        OwnerPassport unset = service("").get(OWNER, RUN);

        assertThat(tunnel.url()).isEqualTo("https://demo.example.com/p/" + CODE);
        assertThat(PassportQrTest.decode(tunnel.qr())).isEqualTo(tunnel.url());
        assertThat(unset.code()).isEqualTo(CODE);
        assertThat(unset.url()).isNull();
        assertThat(unset.qr()).isNull();
    }

    @Test
    void aStoreThatDoesNotAnswerIsATemporaryFailureAndCreatesNoPassport() {
        givenRun().markCompleted(Instant.now());
        String segments = "{\"segments\":[{\"index\":1,\"startMs\":0,\"endMs\":900,\"zh\":\"中文\",\"vi\":\"a\"}]}";
        String key = "runs/" + RUN + "/steps/8/attempts/1/dubbed.mp4";
        List<RunStep> dub = List.of(step(4, "translate", segments, null),
                step(5, "APPROVAL_CHECKPOINT", segments, null),
                step(7, "tts", "{\"voiced\":1,\"reworded\":[]}", null),
                step(8, "compose_dub", "{\"durationMs\":900}", "[{\"name\":\"dubbed.mp4\",\"mime\":\"video/mp4\","
                        + "\"bytes\":3,\"bucket\":\"flowcortex-media\",\"objectKey\":\"" + key + "\"}]"));
        when(steps.findByRunIdOrderByStepOrderAsc(RUN)).thenReturn(dub);
        when(mediaJobs.isDownloadable("flowcortex-media")).thenReturn(true);
        when(mediaJobs.digest("flowcortex-media", key)).thenThrow(new MediaStoreUnavailableException("down", null));

        assertThatThrownBy(() -> service("").create(OWNER, RUN, false))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        verify(passports, never()).insertIfAbsent(any());
    }

    @Test
    void aMalformedCodeIsNotFoundWithoutAQuery() {
        for (String code : List.of("", "short", CODE + "x", "AbC-_9xYz0123456789ab.", "' OR 1=1 --")) {
            assertThatThrownBy(() -> service("").open(code)).as(code).isInstanceOf(NotFoundException.class);
        }
        verifyNoInteractions(passports);
        when(passports.findByCode(anyString())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service("").open(CODE)).isInstanceOf(NotFoundException.class);
        verify(passports).findByCode(CODE);
    }

    private static RunStep step(int order, String type, String output, String outputs) {
        RunStep step = mock(RunStep.class);
        when(step.getRunId()).thenReturn(RUN);
        when(step.getStepOrder()).thenReturn((short) order);
        when(step.getType()).thenReturn(type);
        when(step.getStatus()).thenReturn(RunStepStatus.COMPLETED);
        when(step.getOutput()).thenReturn(output);
        when(step.getOutputs()).thenReturn(outputs);
        when(step.getFinishedAt()).thenReturn(Instant.now());
        return step;
    }
}
