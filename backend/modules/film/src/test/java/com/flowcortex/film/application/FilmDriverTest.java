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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaObjectMissingException;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.workflow.api.RunResultView;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.SystemRunRequest;
import com.flowcortex.workflow.api.SystemRunState;
import com.flowcortex.workflow.api.SystemRuns;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.invocation.InvocationOnMock;

class FilmDriverTest {

    private static final FilmTake.With NOTHING = new FilmTake.With(null, null, null);
    private static final FilmTake.With SAID = new FilmTake.With("Dạ.", "v1", null);

    private final Films film = new Films();
    private final FilmStore store = mock(FilmStore.class);
    private final SystemRuns runs = mock(SystemRuns.class);
    private final FilmPrices prices = mock(FilmPrices.class);
    private final MediaJobs media = mock(MediaJobs.class);
    private final FilmMusic music = FilmMusicTest.set(FilmMusicTest.entry("calm-a", "calm"));
    private final FilmHearing hearing = mock(FilmHearing.class);
    private final FilmDriver driver = new FilmDriver(store, runs, prices, properties(), media, music, hearing,
            Clock.fixed(Films.NOW, ZoneOffset.UTC));

    @BeforeEach
    void stored() {
        when(store.read(film.id)).thenAnswer(call -> Optional.of(film.content()));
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
    void aTryWithoutARunOnAFilmInTheTrashFailsFreeAndStartsNone() {
        film.deletedAt = Films.NOW;
        FilmTake take = film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 1, FilmTake.Status.STARTING, null, null);
        when(runs.started(eq(film.owner), anyString())).thenReturn(Optional.empty());

        driver.advance(film.id);

        verify(store).failStart(take.id(), "film_deleted", Films.NOW);
        verify(runs, never()).start(any(), any(), anyLong(), anyString());
    }

    @Test
    void aTryOfARestoredFilmWithoutAnAgreedTotalDoesNotSpeakOfAPrice() {
        film.ceiling = null;
        FilmTake take = film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 1, FilmTake.Status.STARTING, null, null);
        when(runs.start(any(), any(), eq(-1L), anyString()))
                .thenThrow(new ConflictException(new LocalizedMessage("film.notFound"), "CHANGED"));

        driver.advance(film.id);

        verify(store).failStart(take.id(), "film_deleted", Films.NOW);
    }

    /** Takes a try in the film's rows, as the store would. */
    private Optional<UUID> taken(InvocationOnMock call) {
        return Optional.of(film.take(call.getArgument(1), call.getArgument(2), call.getArgument(3),
                FilmTake.Status.STARTING, null, null).id());
    }

    private void storeTakes() {
        when(store.takeTurn(any(), any(), any(), anyInt(), any(), anyInt(), any())).thenAnswer(this::taken);
        when(store.startTake(any(), any(), any(), anyInt(), any(), any())).thenAnswer(this::taken);
    }

    @Test
    void aTotalAgreedBetweenTheReadingAndTheTakeCoversTheStart() {
        film.ceiling = 100L;
        when(prices.remaining(any(), anyBoolean(), eq(false))).thenReturn(150L);
        when(store.takeTurn(any(), any(), any(), anyInt(), any(), anyInt(), any())).thenAnswer(call -> {
            film.ceiling = 200L;
            return taken(call);
        });
        RunView started = run(UUID.randomUUID());
        when(runs.start(eq(film.owner), any(), anyLong(), anyString())).thenReturn(started);

        driver.advance(film.id);

        verify(runs).start(eq(film.owner), any(), eq(7L), eq("film:" + film.id + ":CHARACTER:" + film.girl.id() + ":1"));
    }

    @Test
    void onePassStartsEveryItemThatMayStartAndPricesEachOnce() {
        storeTakes();
        RunView started = run(UUID.randomUUID());
        when(runs.start(eq(film.owner), any(), eq(7L), anyString())).thenReturn(started);

        driver.advance(film.id);

        // The sheet, the place and the two lines, each read before and after it is taken; then one more reading
        // finds nothing left to start.
        verify(runs, times(4)).start(eq(film.owner), any(), eq(7L), anyString());
        verify(prices, times(5)).remaining(any(), anyBoolean(), eq(true));
        verify(prices, times(4)).remaining(any(), anyBoolean(), eq(false));
        verify(store).takeTurn(film.id, FilmTake.Kind.CHARACTER, film.girl.id(), 1, NOTHING, 4, Films.NOW);
        verify(store).startTake(film.id, FilmTake.Kind.LINE, film.line.id(), 1, SAID, Films.NOW);
    }

    @Test
    void aFilmWithoutAWrittenScriptIsLeftAsItIs() {
        for (Film.ScriptState state : List.of(Film.ScriptState.FAILED, Film.ScriptState.WRITING)) {
            film.scriptState = state;

            driver.advance(film.id);
        }

        verify(store, times(2)).read(film.id);
        verifyNoMoreInteractions(store);
        verifyNoInteractions(runs, prices);
    }

    /** Each try as the store would keep it, and the key of each started run by its id. */
    private Map<UUID, String> storeRuns() {
        storeTakes();
        when(store.takeRunning(any(), any(), any())).thenAnswer(call -> {
            film.takes.replaceAll(take -> !take.id().equals(call.getArgument(0)) ? take
                    : new FilmTake(take.id(), take.kind(), take.itemId(), take.tryNumber(), FilmTake.Status.RUNNING,
                            call.getArgument(1), null, null, null, null, null, take.createdAt(), null, false, null,
                            null));
            return true;
        });
        when(store.settleTake(any(), any(), any())).thenAnswer(call -> {
            FilmTake.Settled end = call.getArgument(1);
            film.takes.replaceAll(take -> !take.id().equals(call.getArgument(0)) ? take
                    : new FilmTake(take.id(), take.kind(), take.itemId(), take.tryNumber(), end.status(),
                            take.runId(), end.failureCode(), end.failureMessage(), end.output(), end.durationMs(),
                            end.credits(), take.createdAt(), call.getArgument(2), false, null, null));
            return true;
        });
        Map<UUID, String> started = new LinkedHashMap<>();
        when(runs.start(eq(film.owner), any(), eq(7L), anyString())).thenAnswer(call -> {
            UUID id = UUID.randomUUID();
            started.put(id, call.getArgument(3));
            return run(id);
        });
        return started;
    }

    /** The run ended well, with the file its item needs. */
    private static SystemRunState made(UUID run, String key) {
        boolean line = key.contains(":LINE:");
        return new SystemRunState(run, "completed", null, null, 7, Films.NOW, Films.NOW,
                List.of(new SystemRunState.Step(1, line ? "generate_speech" : "image.gen", "completed", null,
                        line ? "{\"durationMs\":1500}" : null, List.of(new RunResultView.Output(
                                line ? "speech.wav" : "image-1.png", "media", key, "application/octet-stream", 3)))));
    }

    @Test
    void aPlaceThatFailedOnceIsMadeAgainAndThePicturesThatWaitedForItStartWithoutAPress() {
        Map<UUID, String> started = storeRuns();
        String place = "film:" + film.id + ":PLACE:" + film.yard.id();
        when(runs.states(eq(film.owner), any())).thenAnswer(call -> {
            UUID run = call.<List<UUID>>getArgument(1).getFirst();
            String key = started.get(run);
            return List.of(!key.equals(place + ":1") ? made(run, key) : new SystemRunState(run, "error",
                    "provider_error", "no", 0, Films.NOW, Films.NOW, List.of()));
        });

        driver.advance(film.id);
        assertThat(started).hasSize(4).containsValue(place + ":1");

        driver.advance(film.id);
        assertThat(started.values()).as("the failed place alone, and no picture yet").hasSize(5).endsWith(place + ":2");

        driver.advance(film.id);
        assertThat(started.values()).hasSize(7).endsWith(
                "film:" + film.id + ":PICTURE:" + film.first.id() + ":1",
                "film:" + film.id + ":PICTURE:" + film.second.id() + ":1");
        verify(store, never()).rest(any(), any());
    }

    @Test
    void anItemThatEndsWhileAnotherIsTakenIsNotCountedTwiceAgainstTheAgreedPrice() {
        film.ceiling = 100L;
        FilmTake running = film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 1, FilmTake.Status.RUNNING, null, null);
        when(prices.remaining(any(), eq(false), anyBoolean()))
                .thenAnswer(call -> 100L - FilmSituation.spent(call.getArgument(0), false));
        when(store.takeTurn(any(), eq(FilmTake.Kind.PLACE), any(), anyInt(), any(), anyInt(), any()))
                .thenAnswer(call -> {
            // Another pass settles the sheet between this pass's two readings.
            film.takes.remove(running);
            film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 1, FilmTake.Status.SUCCEEDED, 40L, null);
            return taken(call);
        });
        RunView started = run(UUID.randomUUID());
        when(runs.start(eq(film.owner), any(), anyLong(), anyString())).thenReturn(started);

        driver.advance(film.id);

        verify(runs).start(eq(film.owner), any(), eq(7L), eq("film:" + film.id + ":PLACE:" + film.yard.id() + ":1"));
        verify(runs, never()).start(any(), any(), eq(-1L), anyString());
    }

    @Test
    void aStartThatGivesNoRunEndsThePassAndTheNextStartsNothingNew() {
        storeTakes();
        when(runs.start(any(), any(), anyLong(), anyString())).thenThrow(new IllegalStateException("broken"));

        driver.advance(film.id);
        driver.advance(film.id);

        verify(store).takeTurn(any(), any(), any(), anyInt(), any(), anyInt(), any());
        verify(store, never()).startTake(any(), any(), any(), anyInt(), any(), any());
    }

    @Test
    void oneTryThatCannotBeReadHoldsNeitherTheOthersNorTheNextStart() {
        FilmTake broken = film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 1, FilmTake.Status.RUNNING, null, null);
        FilmTake fine = film.take(FilmTake.Kind.PLACE, film.yard.id(), 1, FilmTake.Status.RUNNING, null, null);
        when(runs.states(film.owner, List.of(broken.runId()))).thenThrow(new IllegalStateException("unreadable"));
        when(runs.states(film.owner, List.of(fine.runId()))).thenReturn(List.of(new SystemRunState(fine.runId(),
                "error", "provider_error", "no", 0, Films.NOW, Films.NOW, List.of())));
        storeTakes();
        RunView started = run(UUID.randomUUID());
        when(runs.start(eq(film.owner), any(), eq(7L), anyString())).thenReturn(started);

        driver.advance(film.id);

        verify(store).settleTake(eq(fine.id()), any(), any());
        verify(store).startTake(film.id, FilmTake.Kind.LINE, film.line.id(), 1, SAID, Films.NOW);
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
        verify(store, never()).startTake(any(), any(), any(), anyInt(), any(), any());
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
        return new FilmDriver(store, runs, prices, properties(), media, music, hearing,
                Clock.fixed(Films.NOW.plus(after), ZoneOffset.UTC));
    }

    /** A captioned film whose mix was taken and has no run yet. */
    private void mixTaken() {
        mixTaken(1);
    }

    private void mixTaken(int number) {
        film.recipeVersion = 2;
        film.storyboard();
        film.shootAgreed = 1000L;
        film.done(FilmTake.Kind.CLIP, film.first.id());
        film.done(FilmTake.Kind.CLIP, film.second.id());
        film.done(FilmTake.Kind.TRACK, film.id);
        film.done(FilmTake.Kind.JOIN, film.id);
        film.take(FilmTake.Kind.MIX, film.id, number, FilmTake.Status.STARTING, null, null);
        RunView run = mock(RunView.class);
        when(run.id()).thenReturn(UUID.randomUUID());
        when(runs.start(any(), any(), anyLong(), anyString())).thenReturn(run);
    }

    private SystemRunRequest started() {
        ArgumentCaptor<SystemRunRequest> request = ArgumentCaptor.forClass(SystemRunRequest.class);
        verify(runs).start(any(), request.capture(), anyLong(), anyString());
        return request.getValue();
    }

    @Test
    void aTrackOfTheSetIsPlayedUnderTheMix() {
        film.musicTrack = "calm-a";
        mixTaken();
        when(media.hasStockSound("content/film-music/calm-a.mp3")).thenReturn(true);

        driver.advance(film.id);

        assertThat(started().sources().getLast())
                .isEqualTo(SystemRunRequest.Source.stock("music", "content/film-music/calm-a.mp3"));
        verify(store, never()).dropMusic(any(), anyString());
    }

    @Test
    void aTrackWhoseFileIsGoneIsDroppedAndTheMixStartsWithoutIt() {
        film.musicTrack = "calm-a";
        mixTaken();
        when(media.hasStockSound("content/film-music/calm-a.mp3")).thenReturn(false);

        driver.advance(film.id);

        verify(store).dropMusic(film.id, "calm-a");
        assertThat(started().sources()).extracting(SystemRunRequest.Source::name)
                .containsExactly("picture", "voices");
    }

    @Test
    void aTrackThatLeftTheSetIsDroppedWithoutAskingTheStore() {
        film.musicTrack = "left-the-set";
        mixTaken();

        driver.advance(film.id);

        verify(store).dropMusic(film.id, "left-the-set");
        verify(media, never()).hasStockSound(anyString());
        assertThat(started().sources()).hasSize(2);
    }

    @Test
    void aStoreThatCannotBeAskedKeepsTheTrackAndTheMixWaits() {
        film.musicTrack = "calm-a";
        mixTaken();
        doThrow(new IllegalStateException("unreachable")).when(media).hasStockSound(anyString());

        driver.advance(film.id);

        verify(store, never()).dropMusic(any(), anyString());
        verify(runs, never()).start(any(), any(), anyLong(), anyString());
        verify(store, never()).failStart(any(), any(), any());
    }

    @Test
    void aMixThatStartedBeforeACrashIsFoundWithoutAskingTheStore() {
        film.musicTrack = "calm-a";
        mixTaken();
        UUID run = UUID.randomUUID();
        when(runs.started(film.owner, "film:" + film.id + ":MIX:" + film.id + ":1")).thenReturn(Optional.of(run));
        doThrow(new IllegalStateException("unreachable")).when(media).hasStockSound(anyString());

        driver.advance(film.id);

        verify(store).takeRunning(any(), eq(run), any());
        verify(runs, never()).start(any(), any(), anyLong(), anyString());
        verify(store, never()).dropMusic(any(), anyString());
    }

    @Test
    void theOwnersMusicIsPlayedUnderTheMix() {
        film.ownMusic = UUID.randomUUID();
        mixTaken();
        when(media.hasFilmMusic(film.owner, film.ownMusic)).thenReturn(true);

        driver.advance(film.id);

        assertThat(started().sources().getLast())
                .isEqualTo(SystemRunRequest.Source.filmPicture("music", film.ownMusic));
        verify(store, never()).loseOwnMusic(any());
    }

    @Test
    void ownMusicThatCannotBeHadIsGivenUpAndTheMixStartsAtOnceWithoutIt() {
        film.ownMusic = UUID.randomUUID();
        mixTaken();
        when(media.hasFilmMusic(film.owner, film.ownMusic)).thenReturn(false);

        driver.advance(film.id);

        verify(store).loseOwnMusic(film.id);
        assertThat(started().sources()).extracting(SystemRunRequest.Source::name)
                .containsExactly("picture", "voices");
    }

    @Test
    void ownMusicGivenUpBeforeIsNotAskedForAgain() {
        film.ownMusic = UUID.randomUUID();
        film.ownMusicGone = true;
        film.musicTrack = "calm-a";
        mixTaken();

        driver.advance(film.id);

        verify(media, never()).hasFilmMusic(any(), any());
        assertThat(started().sources()).hasSize(2);
    }

    @Test
    void aSecondMixPlaysTheOwnersMusicAgainUnderAKeyOfItsOwn() {
        film.ownMusic = UUID.randomUUID();
        film.failed(FilmTake.Kind.MIX, film.id, 1, "compose_failed", true, false);
        mixTaken(2);
        when(media.hasFilmMusic(film.owner, film.ownMusic)).thenReturn(true);

        driver.advance(film.id);

        verify(runs).start(eq(film.owner), any(), anyLong(), eq("film:" + film.id + ":MIX:" + film.id + ":2"));
        assertThat(started().sources()).contains(SystemRunRequest.Source.filmPicture("music", film.ownMusic));
    }

    @Test
    void aStoreThatCannotBeAskedKeepsTheOwnersMusicAndTheMixWaits() {
        film.ownMusic = UUID.randomUUID();
        mixTaken();
        when(media.hasFilmMusic(any(), any())).thenThrow(new IllegalStateException("unreachable"));

        driver.advance(film.id);

        verify(store, never()).loseOwnMusic(any());
        verify(runs, never()).start(any(), any(), anyLong(), anyString());
        verify(store, never()).failStart(any(), any(), any());
    }

    @Test
    void aMixWithTheOwnersMusicThatStartedBeforeACrashIsFoundWithoutAskingTheStore() {
        film.ownMusic = UUID.randomUUID();
        mixTaken();
        UUID run = UUID.randomUUID();
        when(runs.started(film.owner, "film:" + film.id + ":MIX:" + film.id + ":1")).thenReturn(Optional.of(run));

        driver.advance(film.id);

        verify(store).takeRunning(any(), eq(run), any());
        verify(media, never()).hasFilmMusic(any(), any());
        verify(runs, never()).start(any(), any(), anyLong(), anyString());
    }

    private static FilmProperties properties() {
        return new FilmProperties(true, "nano-banana-2-lite", "clip", "720p", "voice", List.of(), 3, 4, 2, 2, 20,
                true, 100);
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
        later(Duration.ofMinutes(1)).advance(film.id);

        film.takes.clear();
        madeButUnreadable(new MediaStoreUnavailableException("connection refused", null));
        later(Duration.ofMinutes(16)).advance(film.id);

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
        when(store.takeTurn(any(), any(), any(), anyInt(), any(), anyInt(), any())).thenReturn(Optional.empty());

        driver.advance(film.id);

        // Refused once, the film asks for no other place in this pass.
        verify(store).takeTurn(any(), any(), any(), anyInt(), any(), anyInt(), any());
        verify(store).takeTurn(film.id, FilmTake.Kind.CLIP, film.first.id(), 1, new FilmTake.With(null, null, null,
                null, List.of(result(FilmTake.Kind.PICTURE, film.first.id()).id())), 3, Films.NOW);
        verify(store, never()).startTake(any(), any(), any(), anyInt(), any(), any());
        verify(store, never()).rest(any(), any());
        verify(runs, never()).start(any(), any(), anyLong(), anyString());
    }

    @Test
    void aLineAndAClipOfAFinishedFilmStartInOnePassEachWithinItsOwnTotal() {
        film.recipeVersion = 2;
        film.finished();
        film.wished(FilmTake.Kind.LINE, film.line.id());
        film.wished(FilmTake.Kind.CLIP, film.first.id());
        when(prices.remaining(any(), eq(false), anyBoolean())).thenReturn(7L);
        when(prices.remaining(any(), eq(true), anyBoolean())).thenReturn(200L);
        // Sixty were spent on the storyboard, 220 on the shoot.
        film.ceiling = 67L;
        film.shootAgreed = 420L;
        RunView started = run(UUID.randomUUID());
        when(runs.start(any(), any(), anyLong(), anyString())).thenReturn(started);
        storeTakes();

        driver.advance(film.id);

        verify(runs).start(eq(film.owner), any(), eq(7L),
                eq("film:" + film.id + ":LINE:" + film.line.id() + ":2"));
        verify(runs).start(eq(film.owner), any(), eq(7L),
                eq("film:" + film.id + ":CLIP:" + film.first.id() + ":2"));
        verify(runs, times(2)).start(any(), any(), anyLong(), anyString());
    }

    @Test
    void aClipAboveTheTotalOfTheShootIsNotPaidFromTheTotalOfTheLines() {
        film.recipeVersion = 2;
        film.finished();
        film.wished(FilmTake.Kind.CLIP, film.first.id());
        when(prices.remaining(any(), eq(false), anyBoolean())).thenReturn(0L);
        when(prices.remaining(any(), eq(true), anyBoolean())).thenReturn(200L);
        film.ceiling = 5000L;
        film.shootAgreed = 419L;
        when(runs.start(any(), any(), eq(-1L), anyString()))
                .thenThrow(new ConflictException(new LocalizedMessage("film.notFound"), "CHANGED"));
        storeTakes();

        driver.advance(film.id);

        verify(store).failStart(any(), eq("price_changed"), any());
        verify(runs, never()).quote(any(), any());
    }

    @Test
    void aPictureOfAShotFilmIsTakenWithTheTriesOfItsSourcesAndStartsNoClip() {
        film.storyboard();
        film.shootAgreed = 1000L;
        film.take(FilmTake.Kind.CLIP, film.first.id(), 1, FilmTake.Status.FAILED, 0L, null);
        film.done(FilmTake.Kind.CLIP, film.second.id());
        FilmTake sheet = result(FilmTake.Kind.CHARACTER, film.girl.id());
        FilmTake place = result(FilmTake.Kind.PLACE, film.yard.id());
        film.with(result(FilmTake.Kind.PICTURE, film.first.id()), null, true, null);
        when(store.takeTurn(any(), any(), any(), anyInt(), any(), anyInt(), any())).thenReturn(Optional.empty());

        driver.advance(film.id);

        verify(store).takeTurn(film.id, FilmTake.Kind.PICTURE, film.first.id(), 2,
                new FilmTake.With(null, null, null, null, List.of(sheet.id(), place.id())), 4, Films.NOW);
        verify(store).takeTurn(any(), any(), any(), anyInt(), any(), anyInt(), any());
        verify(store, never()).startTake(any(), any(), any(), anyInt(), any(), any());
    }

    private FilmTake result(FilmTake.Kind kind, UUID item) {
        return FilmSituation.newest(film.content(), new FilmSituation.Item(kind, item)).orElseThrow();
    }

    @Test
    void aRebuildStartsWithItsVoiceTrackAndTakesTheMixOnlyOnceThatIsMade() {
        film.recipeVersion = 2;
        film.finished();
        film.readAgain(film.line);
        for (FilmTake.Kind kind : List.of(FilmTake.Kind.TRACK, FilmTake.Kind.MIX, FilmTake.Kind.CUT)) {
            film.wished(kind, film.id);
        }
        RunView run = mock(RunView.class);
        when(run.id()).thenReturn(UUID.randomUUID());
        when(runs.start(any(), any(), anyLong(), anyString())).thenReturn(run);
        storeTakes();

        driver.advance(film.id);

        verify(store).startTake(eq(film.id), eq(FilmTake.Kind.TRACK), eq(film.id), eq(2), any(), any());
        verify(store, never()).takeTurn(any(), any(), any(), anyInt(), any(), anyInt(), any());

        film.takes.removeIf(take -> take.status() == FilmTake.Status.STARTING);
        FilmTake track = film.step(FilmTake.Kind.TRACK);
        FilmTake join = result(FilmTake.Kind.JOIN, film.id);
        driver.advance(film.id);

        verify(store).takeTurn(film.id, FilmTake.Kind.MIX, film.id, 2,
                new FilmTake.With(null, null, null, null, List.of(join.id(), track.id())), 2, Films.NOW);
        verify(store, times(1)).takeTurn(any(), any(), any(), anyInt(), any(), anyInt(), any());
        verify(runs).start(eq(film.owner), any(), anyLong(), eq("film:" + film.id + ":MIX:" + film.id + ":2"));
    }

    @Test
    void aFinishedFilmNobodyTouchedStartsNothing() {
        film.finished();
        when(prices.remaining(any(), anyBoolean(), anyBoolean())).thenReturn(0L);

        driver.advance(film.id);

        verify(store).rest(film.id, Films.NOW);
        verify(runs, never()).start(any(), any(), anyLong(), anyString());
    }

    @Test
    void linesAreHeardAfterEverythingElseWasStartedAndAlsoWhenThatFailed() {
        storeTakes();
        RunView started = run(UUID.randomUUID());
        when(runs.start(eq(film.owner), any(), eq(7L), anyString())).thenReturn(started);

        driver.advance(film.id);

        InOrder order = inOrder(runs, hearing);
        order.verify(runs, times(4)).start(eq(film.owner), any(), eq(7L), anyString());
        order.verify(hearing).advance(film.id);

        when(prices.remaining(any(), anyBoolean(), anyBoolean())).thenThrow(new IllegalStateException("no prices"));
        assertThatThrownBy(() -> driver.advance(film.id)).isInstanceOf(IllegalStateException.class);
        verify(hearing, times(2)).advance(film.id);
    }

    @Test
    void aFilmRestsWhileALineOfItIsHeard() {
        film.storyboard();
        film.hearing(film.line, Films.NOW);

        driver.advance(film.id);

        verify(store).rest(film.id, Films.NOW);
    }

    @Test
    void aRestingFilmIsLeftToItsOwner() {
        film.storyboard();

        driver.advance(film.id);

        verify(store).rest(film.id, Films.NOW);
        verify(runs, never()).start(any(), any(), anyLong(), anyString());
    }
}
