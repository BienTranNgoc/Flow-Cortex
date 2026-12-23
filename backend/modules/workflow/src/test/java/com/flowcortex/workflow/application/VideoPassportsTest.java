package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.QrSvg;
import com.flowcortex.workflow.application.VideoPassports.OwnerPassport;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.RunStepStatus;
import com.flowcortex.workflow.domain.VideoPassport;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.VideoPassportRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** What needs no database: the link for each configured address, how the file is read, a malformed code. */
class VideoPassportsTest {

    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID RUN = UUID.randomUUID();
    private static final String CODE = "AbC-_9xYz0123456789abc";
    private static final String BUCKET = "flowcortex-media";
    private static final String KEY = "runs/" + RUN + "/steps/8/attempts/1/dubbed.mp4";

    private final WorkflowRunRepository runs = mock(WorkflowRunRepository.class);
    private final RunStepRepository steps = mock(RunStepRepository.class);
    private final VideoPassportRepository passports = mock(VideoPassportRepository.class);
    private final MediaJobs mediaJobs = mock(MediaJobs.class);

    /** Stands in for the store client's exception of the same name, which this module cannot see. */
    private static final class NoSuchKeyException extends RuntimeException {
    }

    private VideoPassports service(String publicUrl) {
        return new VideoPassports(runs, steps, passports, mediaJobs, Clock.systemUTC(), publicUrl);
    }

    private WorkflowRun givenRun() {
        WorkflowRun run = new WorkflowRun(RUN, UUID.randomUUID(), OWNER, "clip.mp4", Instant.now());
        when(runs.findByIdAndOwnerId(RUN, OWNER)).thenReturn(Optional.of(run));
        return run;
    }

    private void givenFinishedDub() {
        givenRun().markCompleted(Instant.now());
        String segments = "{\"segments\":[{\"index\":1,\"startMs\":0,\"endMs\":900,\"zh\":\"中文\",\"vi\":\"a\"}]}";
        List<RunStep> dub = List.of(step(4, "translate", segments, null),
                step(5, "APPROVAL_CHECKPOINT", segments, null),
                step(7, "tts", "{\"voiced\":1,\"reworded\":[]}", null),
                step(8, "compose_sales_dub", "{\"durationMs\":900}", "[{\"name\":\"dubbed.mp4\",\"mime\":\"video/mp4\","
                        + "\"bytes\":3,\"bucket\":\"" + BUCKET + "\",\"objectKey\":\"" + KEY + "\"}]"));
        when(steps.findByRunIdOrderByStepOrderAsc(RUN)).thenReturn(dub);
        when(mediaJobs.isDownloadable(BUCKET)).thenReturn(true);
    }

    private static VideoPassport passport() {
        return new VideoPassport(UUID.randomUUID(), RUN, CODE, "{}", "ab".repeat(32), 3, false, Instant.now());
    }

    @Test
    void theLinkAndTheCodeFollowTheConfiguredAddressAndAreAbsentWithoutOne() {
        givenRun();
        when(passports.findByRunId(RUN)).thenReturn(Optional.of(passport()));

        OwnerPassport tunnel = service("https://demo.example.com/").get(OWNER, RUN);
        OwnerPassport unset = service("").get(OWNER, RUN);

        assertThat(tunnel.url()).isEqualTo("https://demo.example.com/p/" + CODE);
        assertThat(tunnel.qr()).isEqualTo(QrSvg.dataUrl(tunnel.url()));
        assertThat(unset.code()).isEqualTo(CODE);
        assertThat(unset.url()).isNull();
        assertThat(unset.qr()).isNull();
    }

    @Test
    void theExportedFileIsHashedToItsEndAndClosed() throws Exception {
        givenFinishedDub();
        InputStream file = spy(new ByteArrayInputStream("abc".getBytes(StandardCharsets.US_ASCII)));
        when(mediaJobs.openDownloadable(BUCKET, KEY)).thenReturn(file);
        when(passports.findByRunId(RUN)).thenReturn(Optional.empty(), Optional.of(passport()));

        service("").create(OWNER, RUN, false);

        ArgumentCaptor<VideoPassport> stored = ArgumentCaptor.forClass(VideoPassport.class);
        verify(passports).insertIfAbsent(stored.capture());
        assertThat(stored.getValue().getSha256())
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(stored.getValue().getBytes()).isEqualTo(3);
        verify(file).close();
    }

    @Test
    void aStoreThatDoesNotAnswerIsATemporaryFailureAndCreatesNoPassport() {
        givenFinishedDub();
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("connection reset");
            }
        };
        when(mediaJobs.openDownloadable(BUCKET, KEY)).thenThrow(new MediaStoreUnavailableException("down", null))
                .thenReturn(broken);

        for (int attempt = 0; attempt < 2; attempt++) {
            assertThatThrownBy(() -> service("").create(OWNER, RUN, false))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        }
        verify(passports, never()).insertIfAbsent(any());
    }

    @Test
    void anExportThatIsGoneIsAConflictAndCreatesNoPassport() {
        givenFinishedDub();
        when(mediaJobs.openDownloadable(BUCKET, KEY))
                .thenThrow(new MediaStoreUnavailableException("not opened", new NoSuchKeyException()));

        assertThatThrownBy(() -> service("").create(OWNER, RUN, false))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.localizedDetail().code()).isEqualTo("passport.fileGone"));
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
