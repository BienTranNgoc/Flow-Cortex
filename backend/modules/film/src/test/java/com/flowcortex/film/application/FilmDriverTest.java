package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.api.RunResultView;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.SystemRunState;
import com.flowcortex.workflow.api.SystemRuns;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class FilmDriverTest {

    private final Films film = new Films();
    private final FilmStore store = mock(FilmStore.class);
    private final SystemRuns runs = mock(SystemRuns.class);
    private final FilmPrices prices = mock(FilmPrices.class);
    private final MediaJobs media = mock(MediaJobs.class);
    private final FilmDriver driver = new FilmDriver(store, runs, prices, new FilmProperties(true,
            "nano-banana-2-lite", "clip", "720p", "voice", List.of()), media, Clock.fixed(Films.NOW, ZoneOffset.UTC));

    @BeforeEach
    void stored() {
        when(store.find(film.id)).thenAnswer(call -> Optional.of(film.content().film()));
        when(store.content(any())).thenAnswer(call -> film.content());
        when(prices.remaining(any(), anyBoolean(), anyBoolean())).thenReturn(100L);
        when(runs.quote(eq(film.owner), any())).thenReturn(new WorkflowEstimateView(7, true, List.of()));
    }

    @Test
    void theRunOfATryGivenUpMeanwhileIsStillReadFromTheRun() {
        FilmTake take = film.givenUpWithARun(FilmTake.Kind.CHARACTER, film.girl.id());
        when(runs.states(film.owner, List.of(take.runId()))).thenReturn(List.of(new SystemRunState(take.runId(),
                "error", "provider_error", "no", 4, Films.NOW, Films.NOW, List.of())));

        driver.advance(film.id);

        ArgumentCaptor<FilmTake.Settled> end = ArgumentCaptor.forClass(FilmTake.Settled.class);
        verify(store).settleTake(eq(take.id()), end.capture(), any());
        assertThat(end.getValue().credits()).isEqualTo(4);
        verify(store, never()).rest(any(), any());
    }

    @Test
    void aPictureNoClipCanOpenOnFailsSoThatItIsDrawnAgain() {
        FilmTake take = film.take(FilmTake.Kind.PICTURE, film.first.id(), 1, FilmTake.Status.RUNNING, null, null);
        when(runs.states(film.owner, List.of(take.runId()))).thenReturn(List.of(new SystemRunState(take.runId(),
                "completed", null, null, 9, Films.NOW, Films.NOW, List.of(new SystemRunState.Step(1, "image.gen",
                        "completed", null, null,
                        List.of(new RunResultView.Output("image-1.png", "media", "key.png", "image/png", 3)))))));
        when(media.openDownloadable("media", "key.png")).thenReturn(new ByteArrayInputStream(new byte[] {1}));

        driver.advance(film.id);

        ArgumentCaptor<FilmTake.Settled> end = ArgumentCaptor.forClass(FilmTake.Settled.class);
        verify(store).settleTake(eq(take.id()), end.capture(), any());
        assertThat(end.getValue().failureCode()).isEqualTo("picture_unfit");
        assertThat(end.getValue().credits()).isEqualTo(9);
    }

    @Test
    void aStartPricesTheFilmOnce() {
        when(store.startTake(any(), any(), any(), anyInt(), any())).thenAnswer(call -> Optional.of(
                film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 1, FilmTake.Status.STARTING, null, null).id()));
        RunView started = run(UUID.randomUUID());
        when(runs.start(eq(film.owner), any(), eq(7L), anyString())).thenReturn(started);

        driver.advance(film.id);

        verify(prices).remaining(any(), anyBoolean(), anyBoolean());
        verify(runs).start(eq(film.owner), any(), eq(7L), anyString());
    }

    private RunView run(UUID id) {
        RunView view = mock(RunView.class);
        when(view.id()).thenReturn(id);
        return view;
    }

    @Test
    void aTakenTryWithoutItsRunFindsItByTheSameKeyAndItemAndTry() {
        FilmTake take = film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 2, FilmTake.Status.STARTING, null, null);
        UUID runId = UUID.randomUUID();
        RunView started = run(runId);
        when(runs.start(eq(film.owner), any(), eq(7L), anyString())).thenReturn(started);

        driver.advance(film.id);

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(runs).start(eq(film.owner), any(), eq(7L), key.capture());
        assertThat(key.getValue()).isEqualTo("film:" + film.id + ":CHARACTER:" + film.girl.id() + ":2");
        verify(store).takeRunning(take.id(), runId, Films.NOW);
        verify(store, never()).startTake(any(), any(), any(), anyInt(), any());
    }

    @Test
    void anAboveTheAgreedPriceStartIsAskedAtAnImpossiblePriceSoThatOnlyAnOldRunIsFound() {
        film.ceiling = 1L;
        film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 1, FilmTake.Status.STARTING, null, null);
        RunView started = run(UUID.randomUUID());
        when(runs.start(eq(film.owner), any(), eq(-1L), anyString())).thenReturn(started);

        driver.advance(film.id);

        verify(runs).start(eq(film.owner), any(), eq(-1L), anyString());
        verify(runs, never()).quote(any(), any());
    }

    @Test
    void aMemberWithoutCreditsFailsTheItemAndNothingElseStarts() {
        FilmTake take = film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 1, FilmTake.Status.STARTING, null, null);
        when(runs.start(any(), any(), anyLong(), anyString())).thenThrow(new InsufficientCreditsException(0, 7));

        driver.advance(film.id);

        verify(store).failStart(eq(take.id()), eq("insufficient_credits"), any());
        verify(store, never()).settleTake(any(), any(), any());
    }

    @Test
    void aRestingFilmIsLeftToItsOwner() {
        film.storyboard();

        driver.advance(film.id);

        verify(store).rest(film.id, Films.NOW);
        verify(runs, never()).start(any(), any(), anyLong(), anyString());
    }
}
