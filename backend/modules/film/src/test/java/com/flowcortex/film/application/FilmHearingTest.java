package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.domain.LineHearing;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.film.infrastructure.LineHearingStore;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.SystemRunRequest;
import com.flowcortex.workflow.api.SystemRunState;
import com.flowcortex.workflow.api.SystemRuns;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class FilmHearingTest {

    private final Films film = new Films().storyboard();
    private final FilmStore store = mock(FilmStore.class);
    private final LineHearingStore hearings = mock(LineHearingStore.class);
    private final SystemRuns runs = mock(SystemRuns.class);
    private final FilmTake first = film.sound(film.line);
    private final FilmTake second = film.sound(film.told);

    @BeforeEach
    void stored() {
        when(store.read(film.id)).thenAnswer(call -> Optional.of(film.content()));
        when(hearings.take(eq(film.id), any(), anyInt(), any())).thenReturn(true);
    }

    private FilmHearing hearing(boolean on, Duration later) {
        FilmProperties properties = new FilmProperties(true, "nano-banana-2-lite", "clip", "720p", "voice",
                List.of(), 3, 4, 2, 2, 20, on, 100);
        return new FilmHearing(store, hearings, runs, properties,
                Clock.fixed(Films.NOW.plus(later), ZoneOffset.UTC));
    }

    private void advance() {
        hearing(true, Duration.ZERO).advance(film.id);
    }

    private String key(FilmTake sound) {
        return "film:" + film.id + ":HEARING:" + sound.id() + ":1";
    }

    private UUID starts(FilmTake sound) {
        UUID run = UUID.randomUUID();
        RunView started = mock(RunView.class);
        when(started.id()).thenReturn(run);
        when(runs.start(eq(film.owner), any(), eq(0L), eq(key(sound)))).thenReturn(started);
        return run;
    }

    /** The first line's sound taken before, its run in this state. */
    private void ran(String status, String code, String output) {
        LineHearing open = film.hearing(film.line, Films.NOW);
        film.heardAs(film.told, "trời tối");
        when(runs.states(film.owner, List.of(open.runId()))).thenReturn(List.of(new SystemRunState(open.runId(),
                status, code, "said: bí mật", 0, Films.NOW, null, List.of(new SystemRunState.Step(1, "hear_speech",
                        status, code, output, List.of())))));
    }

    @Test
    void everyNewSoundIsHeardForNothingUnderAKeyOfItsOwn() {
        UUID run = starts(first);
        UUID other = starts(second);

        advance();

        verify(hearings).take(film.id, first.id(), 3, Films.NOW);
        verify(hearings).running(first.id(), run);
        verify(hearings).running(second.id(), other);
        ArgumentCaptor<SystemRunRequest> request = ArgumentCaptor.forClass(SystemRunRequest.class);
        verify(runs).start(eq(film.owner), request.capture(), eq(0L), eq(key(first)));
        assertThat(request.getValue().input()).isNull();
        assertThat(request.getValue().sources())
                .containsExactly(SystemRunRequest.Source.output("line", first.runId(), 1, "speech.wav"));
        SystemRunRequest.Step step = request.getValue().steps().getFirst();
        assertThat(step.type()).isEqualTo("hear_speech");
        assertThat(step.config()).contains("\"language\":\"vi\"", "\"as\":\"audio\"").doesNotContain("Dạ");
    }

    @Test
    void aSoundThatIsNotTakenIsNotStarted() {
        when(hearings.take(any(), any(), anyInt(), any())).thenReturn(false);

        advance();

        verifyNoInteractions(runs);
    }

    @Test
    void aStartThatFailsLeavesTheRowOpenHoldsNoOtherSoundAndThrowsNothing() {
        when(runs.start(any(), any(), anyLong(), eq(key(first)))).thenThrow(new IllegalStateException("broken"));
        UUID other = starts(second);

        assertThatCode(this::advance).doesNotThrowAnyException();

        verify(hearings).running(second.id(), other);
        verify(hearings, never()).failed(any(), anyString(), any());
    }

    @Test
    void aFilmThatCannotBeReadThrowsNothing() {
        when(store.read(film.id)).thenThrow(new IllegalStateException("no database"));

        assertThatCode(this::advance).doesNotThrowAnyException();
    }

    @Test
    void aTakenSoundWithoutItsRunFindsItByTheSameKey() {
        film.heard(new LineHearing(first.id(), null, Films.NOW, null, null, null));
        film.heardAs(film.told, "trời tối");
        UUID run = starts(first);

        advance();

        verify(hearings).running(first.id(), run);
        verify(hearings, never()).take(any(), any(), anyInt(), any());
    }

    @Test
    void theHeardWordsAreKeptWithTheirTimesAlsoWhenThereAreNone() {
        ran("completed", null, "{\"words\":[{\"word\":\"Dạ\",\"startMs\":120,\"endMs\":400}]}");
        advance();
        verify(hearings).heard(first.id(), List.of(new LineHearing.Word("Dạ", 120, 400)), Films.NOW);

        ran("completed", null, "{\"words\":[]}");
        advance();
        verify(hearings).heard(first.id(), List.of(), Films.NOW);
    }

    @Test
    void anAnswerThatHoldsNoWordsWithTimesIsAFailureAndNeverSilence() {
        for (String output : new String[] {null, "text", "{}", "{\"words\":[{\"word\":\"Dạ\"}]}"}) {
            ran("completed", null, output);
            advance();
        }

        verify(hearings, times(4)).failed(first.id(), "output_unreadable", Films.NOW);
        verify(hearings, never()).heard(any(), any(), any());
    }

    @Test
    void aFailedOrMissingRunEndsTheHearingWithItsCodeOnly() {
        ran("error", "input_rejected", null);
        advance();
        verify(hearings).failed(first.id(), "input_rejected", Films.NOW);

        ran("cancelled", null, null);
        advance();
        verify(hearings).failed(first.id(), "run_failed", Films.NOW);

        when(runs.states(any(), any())).thenReturn(List.of());
        advance();
        verify(hearings).failed(first.id(), "run_missing", Films.NOW);
    }

    @Test
    void aHearingUnderWayIsLeftAloneForTenMinutesAndThenGivenUpWithoutAskingForItsRun() {
        ran("running", null, null);
        hearing(true, Duration.ofMinutes(10)).advance(film.id);
        verify(hearings, never()).failed(any(), anyString(), any());

        hearing(true, Duration.ofMinutes(11)).advance(film.id);
        verify(hearings).failed(first.id(), "not_heard_in_time", Films.NOW.plus(Duration.ofMinutes(11)));
        verify(runs).states(any(), any());
    }

    @Test
    void aSoundThatWaitedThroughAHearingNobodyAnsweredIsNotTaken() {
        film.hearing(film.line, Films.NOW);

        hearing(true, Duration.ofMinutes(11)).advance(film.id);

        verify(hearings).failed(first.id(), "not_heard_in_time", Films.NOW.plus(Duration.ofMinutes(11)));
        verify(hearings, never()).take(any(), any(), anyInt(), any());
    }

    @Test
    void inTheTrashNoneStartsAndAnOpenOneEnds() {
        film.deletedAt = Films.NOW;
        film.heard(new LineHearing(first.id(), null, Films.NOW, null, null, null));
        when(runs.started(film.owner, key(first))).thenReturn(Optional.empty());

        advance();

        verify(hearings).failed(first.id(), "film_deleted", Films.NOW);
        verify(hearings, never()).take(any(), any(), anyInt(), any());
        verify(runs, never()).start(any(), any(), anyLong(), anyString());
    }

    @Test
    void switchedOffNoneStartsAndOneUnderWayIsStillReadToItsEnd() {
        ran("completed", null, "{\"words\":[]}");
        film.hearings.removeIf(it -> it.takeId().equals(second.id()));

        hearing(false, Duration.ZERO).advance(film.id);

        verify(hearings).heard(first.id(), List.of(), Films.NOW);
        verify(hearings, never()).take(any(), any(), anyInt(), any());
        verify(runs, never()).start(any(), any(), anyLong(), anyString());
    }
}
