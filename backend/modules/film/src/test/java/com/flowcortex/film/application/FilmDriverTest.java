package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaObjectMissingException;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.workflow.api.RunResultView;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.SystemRunState;
import com.flowcortex.workflow.api.SystemRuns;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

class FilmDriverTest {

    private final Films film = new Films();
    private final FilmStore store = mock(FilmStore.class);
    private final SystemRuns runs = mock(SystemRuns.class);
    private final FilmPrices prices = mock(FilmPrices.class);
    private final MediaJobs media = mock(MediaJobs.class);
    private final FilmDriver driver = new FilmDriver(store, runs, prices, properties(), media,
            Clock.fixed(Films.NOW, ZoneOffset.UTC));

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
        assertThat(end.getValue().credits()).isZero();
        verify(runs).refund(film.owner, take.runId());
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

    private FilmDriver later(Duration after) {
        return new FilmDriver(store, runs, prices, properties(), media,
                Clock.fixed(Films.NOW.plus(after), ZoneOffset.UTC));
    }

    private static FilmProperties properties() {
        return new FilmProperties(true, "nano-banana-2-lite", "clip", "720p", "voice", List.of(), 3, 2, 20);
    }

    private FilmTake madeButUnreadable(RuntimeException why) {
        FilmTake take = film.take(FilmTake.Kind.PICTURE, film.first.id(), 1, FilmTake.Status.RUNNING, null, null);
        when(runs.states(film.owner, List.of(take.runId()))).thenReturn(List.of(new SystemRunState(take.runId(),
                "completed", null, null, 9, Films.NOW, Films.NOW, List.of(new SystemRunState.Step(1, "image.gen",
                        "completed", null, null,
                        List.of(new RunResultView.Output("image-1.png", "media", "key.png", "image/png", 3)))))));
        // Not when(..): a second stubbing would call the first one and throw.
        doThrow(why).when(media).openDownloadable("media", "key.png");
        return take;
    }

    private static RuntimeException gone() {
        return new MediaObjectMissingException("no such object", null);
    }

    @Test
    void aMadeFileTheStoreNoLongerHasFailsTheItemAndItsChargeGoesBackFirst() {
        FilmTake take = madeButUnreadable(gone());

        later(Duration.ofMinutes(16)).advance(film.id);

        ArgumentCaptor<FilmTake.Settled> end = ArgumentCaptor.forClass(FilmTake.Settled.class);
        InOrder order = inOrder(runs, store);
        order.verify(runs).refund(film.owner, take.runId());
        order.verify(store).settleTake(eq(take.id()), end.capture(), any());
        assertThat(end.getValue().failureCode()).isEqualTo("output_missing");
        assertThat(end.getValue().credits()).isZero();
    }

    @Test
    void aMissingFileJustAfterItsRunAndAStoreThatFailsLongAfterAreReadAgain() {
        madeButUnreadable(gone());
        assertThatThrownBy(() -> later(Duration.ofMinutes(1)).advance(film.id))
                .isInstanceOf(MediaObjectMissingException.class);

        madeButUnreadable(new MediaStoreUnavailableException("connection refused", null));
        assertThatThrownBy(() -> later(Duration.ofMinutes(16)).advance(film.id))
                .isInstanceOf(MediaStoreUnavailableException.class);

        verify(store, never()).settleTake(any(), any(), any());
        verify(runs, never()).refund(any(), any());
    }

    @Test
    void aRunThatFoundNoCreditsIsSpelledLikeARefusedStart() {
        FilmTake take = film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 1, FilmTake.Status.RUNNING, null, null);
        when(runs.states(film.owner, List.of(take.runId()))).thenReturn(List.of(new SystemRunState(take.runId(),
                "error", "INSUFFICIENT_CREDITS", "no", 0, Films.NOW, Films.NOW, List.of())));

        driver.advance(film.id);

        ArgumentCaptor<FilmTake.Settled> end = ArgumentCaptor.forClass(FilmTake.Settled.class);
        verify(store).settleTake(eq(take.id()), end.capture(), any());
        assertThat(end.getValue().failureCode()).isEqualTo("insufficient_credits");
    }

    @Test
    void anItemThatCannotBeStartedForFifteenMinutesIsGivenUp() {
        FilmTake take = film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 1, FilmTake.Status.STARTING, null, null);
        when(runs.start(any(), any(), anyLong(), anyString())).thenThrow(new IllegalStateException("broken"));

        later(Duration.ofMinutes(14)).advance(film.id);
        verify(store, never()).failStart(any(), any(), any());
        later(Duration.ofMinutes(16)).advance(film.id);

        verify(store).failStart(eq(take.id()), eq("start_lost"), any());
    }

    @Test
    void aClipIsTakenUnderTheLimitOfAllFilmsAndWaitsAboveIt() {
        film.storyboard();
        film.shootAgreed = 1000L;
        when(store.startClip(any(), any(), anyInt(), anyInt(), any())).thenReturn(Optional.empty());

        driver.advance(film.id);

        verify(store).startClip(film.id, film.first.id(), 1, 3, Films.NOW);
        verify(store, never()).startTake(any(), any(), any(), anyInt(), any());
        verify(store, never()).rest(any(), any());
        verify(runs, never()).start(any(), any(), anyLong(), anyString());
    }

    @Test
    void aRestingFilmIsLeftToItsOwner() {
        film.storyboard();

        driver.advance(film.id);

        verify(store).rest(film.id, Films.NOW);
        verify(runs, never()).start(any(), any(), anyLong(), anyString());
    }
}
