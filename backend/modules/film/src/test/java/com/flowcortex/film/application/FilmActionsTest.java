package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.domain.Voice;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.media.api.AssetFiles;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.ClipRegionBlockedException;
import com.flowcortex.workflow.api.SystemRuns;
import java.text.Normalizer;
import java.text.Normalizer.Form;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Each press: what it refuses, what it records and that a repeat adds nothing. */
class FilmActionsTest {

    private final Films film = new Films();
    private final FilmService films = mock(FilmService.class);
    private final FilmStore store = mock(FilmStore.class);
    private final FilmPrices prices = mock(FilmPrices.class);
    private final SystemRuns runs = mock(SystemRuns.class);
    private final CreditAccounts credits = mock(CreditAccounts.class);
    private final FilmRunner runner = mock(FilmRunner.class);
    private final FilmProperties properties = new FilmProperties(true, "nano-banana-2-lite", "clip", "720p",
            "voice", List.of(new Voice("v1", "a girl", "female"), new Voice("v2", "a man", "male"),
                    new Voice("v3", "a woman", "female")), 3, 4, 2, 2, 20, true, 100);
    private final FilmActions actions = new FilmActions(films, store,
            new FilmViews(mock(AssetFiles.class), prices, runs, properties, FilmMusicTest.set(),
                    mock(MediaJobs.class), "media", Clock.systemUTC()),
            runs, credits, runner,
            new FilmScripts(store, Limits.of(2, 20), Clock.systemUTC()), properties, Clock.systemUTC());

    @BeforeEach
    void prices() {
        when(prices.remaining(any(), eq(false), anyBoolean())).thenReturn(100L);
        when(prices.remaining(any(), eq(true), anyBoolean())).thenReturn(500L);
        when(prices.one(any(), any(), anyBoolean())).thenReturn(7L);
        when(credits.enabled()).thenReturn(true);
        when(credits.balance(film.owner)).thenReturn(1000L);
        when(store.change(any(), any(), any(), any(), any())).thenReturn(true);
        when(store.changeShoot(any(), anyLong(), any(), any(), any())).thenReturn(true);
        when(store.markShootStarted(any(), any(), anyLong(), any(), any())).thenReturn(true);
    }

    private void read() {
        when(films.get(film.owner, film.id)).thenReturn(film.content());
    }

    private static void assertCode(Runnable press, String code) {
        assertThatThrownBy(press::run).isInstanceOfSatisfying(ConflictException.class,
                refused -> org.assertj.core.api.Assertions.assertThat(refused.getCode()).isEqualTo(code));
    }

    @Test
    void theStoryboardPressAgreesToThePriceShown() {
        film.ceiling = null;
        read();

        assertCode(() -> actions.storyboard(film.owner, film.id, 99L), "FILM_PRICE_CHANGED");
        actions.storyboard(film.owner, film.id, 100L);

        verify(store).change(eq(film.id), eq(100L), eq(Films.NOW), eq(List.of()), any());
        verify(runner).advance(film.id);
    }

    @Test
    void theShootPressChecksPriceBalanceAndRegionThenMarksOnce() {
        film.storyboard();
        read();

        assertCode(() -> actions.shoot(film.owner, film.id, 499L), "FILM_PRICE_CHANGED");
        when(credits.balance(film.owner)).thenReturn(499L);
        assertThatThrownBy(() -> actions.shoot(film.owner, film.id, 500L))
                .isInstanceOfSatisfying(InsufficientCreditsException.class, refused -> {
                    assertThat(refused.balance()).isEqualTo(499);
                    assertThat(refused.required()).isEqualTo(500);
                });
        when(credits.balance(film.owner)).thenReturn(500L);
        doThrow(new ClipRegionBlockedException()).when(runs).requireClipRegion();
        assertThatThrownBy(() -> actions.shoot(film.owner, film.id, 500L))
                .isInstanceOf(ClipRegionBlockedException.class);
        verify(store, never()).markShootStarted(any(), any(), anyLong(), any(), any());

        org.mockito.Mockito.reset(runs);
        actions.shoot(film.owner, film.id, 500L);
        verify(store).markShootStarted(eq(film.owner), eq(film.id), eq(500L), eq(Films.NOW), any());
    }

    @Test
    void aFilmPlannedAboveTheLimitIsRefusedWithBothNumbersBeforeAnyPrice() {
        film.storyboard();
        film.scene(160);
        read();

        assertThatThrownBy(() -> actions.shoot(film.owner, film.id, 500L))
                .isInstanceOfSatisfying(ConflictException.class, refused -> {
                    assertThat(refused.getCode()).isEqualTo("FILM_TOO_LONG");
                    assertThat(refused.getMessage()).contains("171", "170");
                });

        verifyNoInteractions(prices, store, runs, runner);
    }

    @Test
    void aFilmPlannedAtTheLimitIsShot() {
        film.storyboard();
        film.done(FilmTake.Kind.PICTURE, film.scene(157).id());
        read();

        actions.shoot(film.owner, film.id, 500L);

        verify(store).markShootStarted(eq(film.owner), eq(film.id), eq(500L), eq(Films.NOW), any());
    }

    /** The film as read, now with this many scenes of 8 seconds, each with its picture, and no line. */
    private void readWithScenesOfEightSeconds(int count) {
        film.done(FilmTake.Kind.CHARACTER, film.girl.id());
        film.done(FilmTake.Kind.PLACE, film.yard.id());
        List<Film.Scene> scenes = IntStream.rangeClosed(1, count)
                .mapToObj(position -> new Film.Scene(UUID.randomUUID(), position, film.yard.id(), 8, "night",
                        "summary", "picture", "motion", List.of(film.girl.id())))
                .toList();
        scenes.forEach(scene -> film.done(FilmTake.Kind.PICTURE, scene.id()));
        Film.Content now = film.content();
        when(films.get(film.owner, film.id)).thenReturn(new Film.Content(now.film(), now.characters(), now.places(),
                scenes, List.of(), now.takes()));
    }

    @Test
    void aFilmOfTwentyOneScenesOfEightSecondsIsShot() {
        readWithScenesOfEightSeconds(21);

        actions.shoot(film.owner, film.id, 500L);

        verify(store).markShootStarted(eq(film.owner), eq(film.id), eq(500L), eq(Films.NOW), any());
    }

    @Test
    void anOlderFilmOfTwentyFourScenesIsMeasuredByItsOwnScenes() {
        readWithScenesOfEightSeconds(24);

        assertThatThrownBy(() -> actions.shoot(film.owner, film.id, 500L))
                .isInstanceOfSatisfying(ConflictException.class, refused -> {
                    assertThat(refused.getCode()).isEqualTo("FILM_TOO_LONG");
                    assertThat(refused.getMessage()).contains("192", "170");
                });

        verifyNoInteractions(store, runs, runner);
    }

    @ParameterizedTest
    @EnumSource(names = {"CHARACTER", "PLACE"})
    void aSheetOrPlaceBeingDrawnAgainHoldsTheShoot(FilmTake.Kind kind) {
        film.storyboard();
        film.take(kind, kind == FilmTake.Kind.PLACE ? film.yard.id() : film.girl.id(), 2, FilmTake.Status.RUNNING,
                null, null);
        read();

        assertCode(() -> actions.shoot(film.owner, film.id, 500L), "FILM_NOT_READY");

        verifyNoInteractions(store, runs, runner);
    }

    @Test
    void anItemNeverMadeIsNotMadeAgain() {
        film.done(FilmTake.Kind.CHARACTER, film.girl.id());
        film.failed(FilmTake.Kind.PLACE, film.yard.id(), 2, "run_timeout", true, false);
        read();

        assertCode(() -> redo(film.first.id(), FilmActions.Redone.PICTURE, null, 0, 7L), "FILM_ITEM_RUNNING");

        verifyNoInteractions(store, runner);
    }

    @Test
    void aSecondShootPressAddsNothingAndAnIncompleteStoryboardIsRefused() {
        read();
        assertCode(() -> actions.shoot(film.owner, film.id, 500L), "FILM_NOT_READY");

        film.storyboard();
        film.shootAgreed = 1000L;
        read();
        actions.shoot(film.owner, film.id, 500L);

        verifyNoInteractions(store, runs, runner);
    }

    @Test
    void resumeIsRefusedWhileOnlyAnotherItemIsMadeAgain() {
        film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 2, FilmTake.Status.RUNNING, null, null);
        film.take(FilmTake.Kind.PLACE, film.yard.id(), 2, FilmTake.Status.FAILED, 0L, null);
        film.done(FilmTake.Kind.LINE, film.line.id());
        film.done(FilmTake.Kind.LINE, film.told.id());
        read();

        assertCode(() -> actions.resume(film.owner, film.id, 100L), "FILM_ACTION_NOT_OFFERED");

        verify(store, never()).change(any(), any(), any(), any(), any());
    }

    @Test
    void resumeAsksForTheNextTryOfEveryFailedItemAtANewlyAgreedPrice() {
        FilmTake sheet = film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 2, FilmTake.Status.FAILED, 7L, null);
        FilmTake place = film.take(FilmTake.Kind.PLACE, film.yard.id(), 2, FilmTake.Status.FAILED, 0L, null);
        film.done(FilmTake.Kind.LINE, film.line.id());
        film.done(FilmTake.Kind.LINE, film.told.id());
        read();

        actions.resume(film.owner, film.id, 100L);

        verify(store).change(eq(film.id), eq(127L), eq(Films.NOW),
                eq(List.of(new FilmStore.Wish(sheet.id(), FilmTake.Status.FAILED, null),
                        new FilmStore.Wish(place.id(), FilmTake.Status.FAILED, null))), any());
        verify(runner).advance(film.id);
        verifyNoInteractions(runs);
    }

    @Test
    void aFailedClipIsShotAgainAloneAtItsOwnPriceWhileAnotherRunsAndTheTotalStays() {
        film.storyboard();
        film.shootAgreed = 500L;
        FilmTake failed = film.take(FilmTake.Kind.CLIP, film.first.id(), 1, FilmTake.Status.FAILED, 0L, null);
        film.take(FilmTake.Kind.CLIP, film.second.id(), 1, FilmTake.Status.RUNNING, null, null);
        when(prices.clip(any(), anyBoolean())).thenReturn(200L);
        read();
        List<FilmActions.Retake> scene = again(film.first, 1);
        assertCode(() -> actions.reshoot(film.owner, film.id, again(film.first, 0), 200L), "FILM_ACTION_NOT_OFFERED");

        assertThatThrownBy(() -> actions.reshoot(film.owner, film.id, scene, 199L)).isInstanceOfSatisfying(
                FilmPriceChangedException.class, refused -> assertThat(refused.credits()).isEqualTo(200L));
        when(credits.balance(film.owner)).thenReturn(199L);
        assertThatThrownBy(() -> actions.reshoot(film.owner, film.id, scene, 200L))
                .isInstanceOf(InsufficientCreditsException.class);
        when(credits.balance(film.owner)).thenReturn(200L);
        doThrow(new ClipRegionBlockedException()).when(runs).requireClipRegion();
        assertThatThrownBy(() -> actions.reshoot(film.owner, film.id, scene, 200L))
                .isInstanceOf(ClipRegionBlockedException.class);
        verify(store, never()).askAgain(any(), anyBoolean(), any(), any(), any());

        org.mockito.Mockito.reset(runs);
        actions.reshoot(film.owner, film.id, scene, 200L);
        verify(store).askAgain(eq(film.id), eq(true), isNull(),
                eq(List.of(new FilmStore.Wish(failed.id(), FilmTake.Status.FAILED, null))), any());

        // The other scene is under way: a press for it adds nothing.
        actions.reshoot(film.owner, film.id, again(film.second, 1), 200L);
        verify(runner).advance(film.id);
        verify(store, never()).changeShoot(any(), anyLong(), any(), any(), any());
        assertCode(() -> actions.reshoot(film.owner, film.id,
                List.of(new FilmActions.Retake(film.first.id(), 1, "slowly")), 200L), "FILM_ACTION_NOT_OFFERED");
    }

    private static List<FilmActions.Retake> again(Film.Scene scene, int after) {
        return List.of(new FilmActions.Retake(scene.id(), after, null));
    }

    @Test
    void aSceneMadeAtItsFirstTryAnUnknownOneAndAShootNotBegunAreNotOffered() {
        film.storyboard();
        read();
        assertCode(() -> actions.reshoot(film.owner, film.id, again(film.first, 0), 0L), "FILM_ACTION_NOT_OFFERED");

        film.shootAgreed = 1000L;
        film.done(FilmTake.Kind.CLIP, film.first.id());
        read();
        assertCode(() -> actions.reshoot(film.owner, film.id, again(film.first, 1), 0L), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> actions.reshoot(film.owner, film.id,
                List.of(new FilmActions.Retake(UUID.randomUUID(), 0, null)), 0L), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> actions.reshoot(film.owner, film.id, List.of(), 0L), "FILM_ACTION_NOT_OFFERED");
        verifyNoInteractions(store, runner);
    }

    @Test
    void aRefusedPriceCarriesThePriceOfNow() {
        film.storyboard();
        read();

        assertThatThrownBy(() -> actions.shoot(film.owner, film.id, 499L)).isInstanceOfSatisfying(
                FilmPriceChangedException.class, refused -> assertThat(refused.credits()).isEqualTo(500L));
        when(prices.remaining(any(), eq(true), anyBoolean())).thenReturn(null);
        assertThatThrownBy(() -> actions.shoot(film.owner, film.id, 500L)).isInstanceOfSatisfying(
                FilmPriceChangedException.class, refused -> assertThat(refused.credits()).isNull());
    }

    @Test
    void aPressRefusedForPriceOrBalanceJoinsTheShootStartedMeanwhile() {
        film.storyboard();
        Film.Content before = film.content();
        film.shootAgreed = 500L;
        Film.Content started = film.content();
        when(films.get(film.owner, film.id)).thenReturn(before, started, before, started);

        actions.shoot(film.owner, film.id, 499L);
        when(credits.balance(film.owner)).thenReturn(0L);
        actions.shoot(film.owner, film.id, 500L);

        verifyNoInteractions(store, runner);
    }

    @Test
    void aResumeWithClipsLeftIsRefusedFromABlockedRegion() {
        film.storyboard();
        film.shootAgreed = 1000L;
        film.take(FilmTake.Kind.CLIP, film.first.id(), 1, FilmTake.Status.FAILED, 0L, null);
        film.done(FilmTake.Kind.CLIP, film.second.id());
        read();
        doThrow(new ClipRegionBlockedException()).when(runs).requireClipRegion();

        assertThatThrownBy(() -> actions.resume(film.owner, film.id, 500L))
                .isInstanceOf(ClipRegionBlockedException.class);

        verify(store, never()).changeShoot(any(), anyLong(), any(), any(), any());
    }

    private FilmTake result(FilmTake.Kind kind, UUID item) {
        return FilmSituation.newest(film.content(), new FilmSituation.Item(kind, item)).orElseThrow();
    }

    private void redo(UUID item, FilmActions.Redone kind, String note, int after, long agreed) {
        actions.redo(film.owner, film.id, item, kind, note, after, agreed);
    }

    @Test
    void aMadePictureIsAskedForAgainWithItsNoteAndItsPriceRaisesTheTotal() {
        film.storyboard();
        FilmTake made = result(FilmTake.Kind.PICTURE, film.first.id());
        read();
        when(prices.remaining(any(), eq(false), anyBoolean())).thenReturn(0L);

        redo(film.first.id(), FilmActions.Redone.PICTURE, "  [x] add a moon ", 1, 7L);

        // Sixty spent, nothing left to make, seven for this picture.
        verify(store).change(eq(film.id), eq(67L), eq(Films.NOW), eq(List.of(new FilmStore.Wish(made.id(),
                FilmTake.Status.SUCCEEDED, new FilmTake.With(null, null, "add a moon")))), any());
        verify(runner).advance(film.id);
    }

    @Test
    void aRefusedChangeWritesNothing() {
        film.storyboard();
        read();
        when(prices.remaining(any(), eq(false), anyBoolean())).thenReturn(0L);
        UUID picture = film.first.id();

        assertCode(() -> redo(picture, FilmActions.Redone.PICTURE, null, 0, 7L), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> redo(UUID.randomUUID(), FilmActions.Redone.PICTURE, null, 1, 7L),
                "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> redo(picture, FilmActions.Redone.PICTURE, null, 1, 8L), "FILM_PRICE_CHANGED");
        assertThatThrownBy(() -> redo(film.line.id(), FilmActions.Redone.LINE, "slower", 1, 7L))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        refused -> assertThat(refused.getCode()).isEqualTo("FILM_NOTE_NOT_TAKEN"));
        for (String same : new String[] {" ", "[khẽ]", "Dạ.", "  dạ. "}) {
            assertThatThrownBy(() -> actions.rewrite(film.owner, film.id, film.line.id(), same, 1, 7L))
                    .isInstanceOfSatisfying(UnprocessableEntityException.class, refused -> {
                        assertThat(refused.getCode()).isEqualTo("FILM_WORDS_UNCHANGED");
                        // Its sentence says what to do next.
                        assertThat(refused.getDetail().code()).isEqualTo("film.words.unchanged");
                    });
        }
        film.take(FilmTake.Kind.PICTURE, picture, 2, FilmTake.Status.RUNNING, null, null);
        read();
        assertCode(() -> redo(picture, FilmActions.Redone.PICTURE, null, 1, 7L), "FILM_ITEM_RUNNING");
        film.shootAgreed = 1000L;
        read();
        assertCode(() -> redo(picture, FilmActions.Redone.PICTURE, null, 2, 7L), "FILM_ACTION_NOT_OFFERED");

        verify(store, never()).change(any(), any(), any(), any(), any());
        verifyNoInteractions(runner);
    }

    @Test
    void aLostWriteReadsTheFilmAgainAndFiveOfThemSayBusy() {
        film.storyboard();
        Film.Content before = film.content();
        film.take(FilmTake.Kind.PICTURE, film.first.id(), 2, FilmTake.Status.RUNNING, null, null);
        Film.Content running = film.content();
        when(films.get(film.owner, film.id)).thenReturn(before, running);
        when(prices.remaining(any(), eq(false), anyBoolean())).thenReturn(0L);
        when(store.change(any(), any(), any(), any(), any())).thenReturn(false);

        assertCode(() -> redo(film.first.id(), FilmActions.Redone.PICTURE, null, 1, 7L), "FILM_ITEM_RUNNING");

        when(films.get(film.owner, film.id)).thenReturn(before);
        assertCode(() -> redo(film.first.id(), FilmActions.Redone.PICTURE, null, 1, 7L), "FILM_BUSY");
        verify(store, times(6)).change(any(), any(), any(), any(), any());
        verifyNoInteractions(runner);
    }

    @Test
    void anotherVoiceReadsOnlyTheLinesThatHaveAnotherOneForTheirPrice() {
        film.storyboard();
        read();
        when(prices.remaining(any(), eq(false), anyBoolean())).thenReturn(0L);
        FilmTake told = result(FilmTake.Kind.LINE, film.told.id());

        assertCode(() -> actions.voice(film.owner, film.id, "narrator", "v9", 7L), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> actions.voice(film.owner, film.id, "narrator", "v2", 7L), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> actions.voice(film.owner, film.id, UUID.randomUUID().toString(), "v3", 7L),
                "FILM_ACTION_NOT_OFFERED");
        actions.voice(film.owner, film.id, "narrator", "v3", 7L);

        verify(store).change(eq(film.id), eq(67L), eq(Films.NOW), eq(List.of(new FilmStore.Wish(told.id(),
                FilmTake.Status.SUCCEEDED, new FilmTake.With("Trời tối.", "v3", null)))), any());
    }

    @Test
    void anotherVoiceReadsEveryLineOfTheSpeakerThatHasAnotherOneInOnePress() {
        film.storyboard();
        Film.Line second = new Film.Line(UUID.randomUUID(), film.second.id(), 3, null, "Gió lên.", "");
        Film.Line already = new Film.Line(UUID.randomUUID(), film.second.id(), 4, null, "Mưa rơi.", "");
        film.done(FilmTake.Kind.LINE, second.id());
        film.with(film.take(FilmTake.Kind.LINE, already.id(), 1, FilmTake.Status.SUCCEEDED, 10L, 1500),
                new FilmTake.With("Mưa rơi.", "v3", null), false, null);
        Film.Content now = film.content();
        when(films.get(film.owner, film.id)).thenReturn(new Film.Content(now.film(), now.characters(), now.places(),
                now.scenes(), List.of(film.line, film.told, second, already), now.takes()));
        when(prices.remaining(any(), eq(false), anyBoolean())).thenReturn(0L);

        assertCode(() -> actions.voice(film.owner, film.id, "narrator", "v3", 7L), "FILM_PRICE_CHANGED");
        actions.voice(film.owner, film.id, "narrator", "v3", 14L);

        // Eighty spent, nothing left to make, two lines of seven.
        verify(store).change(eq(film.id), eq(94L), eq(Films.NOW), eq(List.of(
                new FilmStore.Wish(result(FilmTake.Kind.LINE, film.told.id()).id(), FilmTake.Status.SUCCEEDED,
                        new FilmTake.With("Trời tối.", "v3", null)),
                new FilmStore.Wish(result(FilmTake.Kind.LINE, second.id()).id(), FilmTake.Status.SUCCEEDED,
                        new FilmTake.With("Gió lên.", "v3", null)))), any());
        verify(runner).advance(film.id);
    }

    private static FilmStore.Wish again(FilmTake made, String note, String all) {
        return new FilmStore.Wish(made.id(), FilmTake.Status.SUCCEEDED,
                new FilmTake.With(null, null, note, all, null));
    }

    @Test
    void aLookAsksForItsSubjectAndEveryPictureThatShowsItAtOneExactPrice() {
        film.storyboard();
        FilmTake sheet = result(FilmTake.Kind.CHARACTER, film.girl.id());
        FilmTake first = result(FilmTake.Kind.PICTURE, film.first.id());
        FilmTake second = film.with(result(FilmTake.Kind.PICTURE, film.second.id()),
                new FilmTake.With(null, null, "add a moon"), false, null);
        read();
        when(prices.remaining(any(), eq(false), anyBoolean())).thenReturn(0L);

        assertCode(() -> actions.look(film.owner, film.id, film.girl.id(), "a red dress", 1, 20L),
                "FILM_PRICE_CHANGED");
        assertCode(() -> actions.look(film.owner, film.id, film.girl.id(), "a red dress", 0, 21L),
                "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> actions.look(film.owner, film.id, UUID.randomUUID(), "a red dress", 1, 21L),
                "FILM_ACTION_NOT_OFFERED");
        assertLook(" [x] ", "FILM_LOOK_MISSING");
        verify(store, never()).change(any(), any(), any(), any(), any());
        actions.look(film.owner, film.id, film.girl.id(), " a  red dress ", 1, 21L);

        // Sixty spent, nothing left to make, three runs of seven.
        verify(store).change(eq(film.id), eq(81L), eq(Films.NOW), eq(List.of(again(sheet, "a red dress", null),
                again(first, null, null), again(second, "add a moon", null))), any());
    }

    private void assertLook(String change, String code) {
        assertThatThrownBy(() -> actions.look(film.owner, film.id, film.girl.id(), change, 1, 21L))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        refused -> assertThat(refused.getCode()).isEqualTo(code));
    }

    @Test
    void aChangeOfAllScenesWaitsForAPictureAboutToBeRepeated() {
        film.done(FilmTake.Kind.CHARACTER, film.girl.id());
        film.done(FilmTake.Kind.PLACE, film.yard.id());
        film.done(FilmTake.Kind.LINE, film.line.id());
        film.done(FilmTake.Kind.LINE, film.told.id());
        film.done(FilmTake.Kind.PICTURE, film.second.id());
        film.failed(FilmTake.Kind.PICTURE, film.first.id(), 1, "provider_timeout", true, false);
        read();
        when(prices.remaining(any(), eq(false), anyBoolean())).thenReturn(0L);

        assertCode(() -> actions.look(film.owner, film.id, null, "at dusk", null, 14L), "FILM_ITEM_RUNNING");

        verify(store, never()).change(any(), any(), any(), any(), any());
    }

    @Test
    void aSceneIsNotShotAgainWhileItsPictureIsReplaced() {
        film.storyboard();
        film.shootAgreed = 1000L;
        film.failed(FilmTake.Kind.CLIP, film.first.id(), 1, "provider_timeout", true, false);
        film.take(FilmTake.Kind.PICTURE, film.first.id(), 2, FilmTake.Status.RUNNING, null, null);
        read();

        assertCode(() -> actions.reshoot(film.owner, film.id, again(film.first, 1), 200L), "FILM_ITEM_RUNNING");

        verify(store, never()).askAgain(any(), anyBoolean(), any(), any(), any());
    }

    @Test
    void theSameLookAgainChangesNothing() {
        film.storyboard();
        film.with(result(FilmTake.Kind.CHARACTER, film.girl.id()), new FilmTake.With(null, null, "A red dress"),
                false, null);
        read();
        when(prices.remaining(any(), eq(false), anyBoolean())).thenReturn(0L);

        assertLook("a  red DRESS", "FILM_LOOK_UNCHANGED");

        film.with(result(FilmTake.Kind.PICTURE, film.first.id()), new FilmTake.With(null, null, null, "at dusk", null),
                false, null);
        FilmTake second = result(FilmTake.Kind.PICTURE, film.second.id());
        read();
        actions.look(film.owner, film.id, null, "at dusk", null, 7L);
        verify(store).change(eq(film.id), eq(67L), eq(Films.NOW), eq(List.of(again(second, null, "at dusk"))), any());

        film.with(second, new FilmTake.With(null, null, null, "at dusk", null), false, null);
        read();
        assertThatThrownBy(() -> actions.look(film.owner, film.id, null, "At Dusk", null, 0L))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        refused -> assertThat(refused.getCode()).isEqualTo("FILM_LOOK_UNCHANGED"));
    }

    @Test
    void aLaterRedoKeepsTheChangeForAllScenesAndASubjectIsRedrawnAloneButNotBesideItsPictures() {
        film.storyboard();
        FilmTake picture = film.with(result(FilmTake.Kind.PICTURE, film.first.id()),
                new FilmTake.With(null, null, "add a moon", "at dusk", List.of()), false, null);
        FilmTake place = result(FilmTake.Kind.PLACE, film.yard.id());
        read();
        when(prices.remaining(any(), eq(false), anyBoolean())).thenReturn(0L);

        redo(film.first.id(), FilmActions.Redone.PICTURE, "", 1, 7L);
        verify(store).change(eq(film.id), eq(67L), eq(Films.NOW), eq(List.of(again(picture, null, "at dusk"))), any());
        redo(film.yard.id(), FilmActions.Redone.PLACE, "in the rain", 1, 7L);
        verify(store).change(eq(film.id), eq(67L), eq(Films.NOW), eq(List.of(again(place, "in the rain", null))),
                any());

        film.take(FilmTake.Kind.PICTURE, film.first.id(), 2, FilmTake.Status.RUNNING, null, null);
        read();
        assertCode(() -> redo(film.yard.id(), FilmActions.Redone.PLACE, null, 1, 7L), "FILM_ITEM_RUNNING");
        assertCode(() -> actions.look(film.owner, film.id, film.girl.id(), "older", 1, 21L), "FILM_ITEM_RUNNING");
    }

    @Test
    void afterTheShootAPictureWithoutAClipIsAskedForAgainAndTheShootStaysAsItIs() {
        film.storyboard();
        film.shootAgreed = 1000L;
        film.take(FilmTake.Kind.CLIP, film.first.id(), 1, FilmTake.Status.FAILED, 0L, null);
        film.done(FilmTake.Kind.CLIP, film.second.id());
        FilmTake picture = result(FilmTake.Kind.PICTURE, film.first.id());
        read();
        when(prices.remaining(any(), eq(false), anyBoolean())).thenReturn(0L);
        when(store.changeShot(any(), any(), any(), any(), any())).thenReturn(true);

        redo(film.first.id(), FilmActions.Redone.PICTURE, null, 1, 7L);

        verify(store).changeShot(eq(film.id), eq(67L), eq(Films.NOW), eq(List.of(again(picture, null, null))), any());
        assertCode(() -> redo(film.second.id(), FilmActions.Redone.PICTURE, null, 1, 7L), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> redo(film.girl.id(), FilmActions.Redone.CHARACTER, null, 1, 7L), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> actions.look(film.owner, film.id, null, "at dusk", null, 7L), "FILM_ACTION_NOT_OFFERED");
        verify(store, never()).change(any(), any(), any(), any(), any());
        verify(store, never()).agree(any(), anyBoolean(), anyLong(), any());
    }

    /** A finished film with captions, of which nothing is left to pay but a rebuild at 150. */
    private void finished() {
        film.recipeVersion = 2;
        film.finished();
        when(prices.remaining(any(), anyBoolean(), anyBoolean())).thenReturn(0L);
        when(prices.rebuild(any(), anyBoolean())).thenReturn(150L);
        when(store.changeShot(any(), any(), any(), any(), any())).thenReturn(true);
        when(store.changeShoot(any(), anyLong(), any(), any(), any())).thenReturn(true);
    }

    private FilmStore.Wish step(FilmTake.Kind kind) {
        FilmTake newest = result(kind, film.id);
        return new FilmStore.Wish(newest.id(), newest.status(), null);
    }

    @Test
    void aRebuildAsksForTheStepsOutOfDateAndRaisesTheShootsTotalOnTheReadingItWasDecidedOn() {
        finished();
        film.readAgain(film.line);
        read();

        assertCode(() -> actions.rebuild(film.owner, film.id, 3, 150L), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> actions.rebuild(film.owner, film.id, null, 150L), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> actions.rebuild(film.owner, film.id, 4, 200L), "FILM_PRICE_CHANGED");
        when(credits.balance(film.owner)).thenReturn(149L);
        assertThatThrownBy(() -> actions.rebuild(film.owner, film.id, 4, 150L))
                .isInstanceOf(InsufficientCreditsException.class);
        verify(store, never()).changeShoot(any(), anyLong(), any(), any(), any());

        when(credits.balance(film.owner)).thenReturn(150L);
        actions.rebuild(film.owner, film.id, 4, 150L);

        // Two clips at ten and four steps at fifty were spent on the shoot.
        verify(store).changeShoot(eq(film.id), eq(370L), eq(Films.NOW), eq(List.of(step(FilmTake.Kind.TRACK),
                step(FilmTake.Kind.MIX), step(FilmTake.Kind.CUT))), any());
        verify(runner).advance(film.id);
        verify(store, never()).agree(any(), anyBoolean(), anyLong(), any());
        verify(store, never()).askAgain(any(), anyBoolean(), any(), any(), any());
        verifyNoInteractions(runs);
    }

    @Test
    void aFilmThatMatchesItsLinesIsNotPutTogetherAgainAndALatePressAfterARebuildMakesNothing() {
        finished();
        read();
        assertCode(() -> actions.rebuild(film.owner, film.id, 4, 150L), "FILM_ACTION_NOT_OFFERED");

        film.readAgain(film.line);
        film.step(FilmTake.Kind.TRACK);
        film.step(FilmTake.Kind.MIX);
        film.step(FilmTake.Kind.CUT);
        film.readAgain(film.line);
        read();
        assertCode(() -> actions.rebuild(film.owner, film.id, 4, 150L), "FILM_ACTION_NOT_OFFERED");

        verify(store, never()).changeShoot(any(), anyLong(), any(), any(), any());
        verifyNoInteractions(runner);
    }

    @Test
    void ofTwoRebuildPressesDecidedOnOneReadingTheSecondJoinsTheFirst() {
        finished();
        film.readAgain(film.line);
        Film.Content before = film.content();
        film.wished(FilmTake.Kind.TRACK, film.id);
        film.wished(FilmTake.Kind.MIX, film.id);
        film.wished(FilmTake.Kind.CUT, film.id);
        when(films.get(film.owner, film.id)).thenReturn(before, film.content());
        when(store.changeShoot(any(), anyLong(), any(), any(), any())).thenReturn(false);

        actions.rebuild(film.owner, film.id, 4, 150L);

        verify(store, times(1)).changeShoot(any(), anyLong(), any(), any(), any());
        verifyNoInteractions(runner);
    }

    @Test
    void aFilmBackFromTheTrashAgreesToAShootTotalAgain() {
        finished();
        film.readAgain(film.line);
        film.shootAgreed = 0L;
        film.ceiling = null;
        read();

        actions.rebuild(film.owner, film.id, 4, 150L);

        verify(store).changeShoot(eq(film.id), eq(370L), any(), any(), any());
    }

    @Test
    void aLineOfAFinishedFilmIsRewrittenButNotWhileARebuildWaitsOrRuns() {
        finished();
        FilmTake line = result(FilmTake.Kind.LINE, film.line.id());
        read();

        actions.rewrite(film.owner, film.id, film.line.id(), "Vâng ạ.", 1, 7L);

        verify(store).changeShot(eq(film.id), eq(67L), eq(Films.NOW), eq(List.of(new FilmStore.Wish(line.id(),
                FilmTake.Status.SUCCEEDED, new FilmTake.With("Vâng ạ.", "v1", null)))), any());

        FilmTake wished = film.wished(FilmTake.Kind.CUT, film.id);
        read();
        assertCode(() -> actions.rewrite(film.owner, film.id, film.line.id(), "Vâng ạ.", 1, 7L),
                "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> actions.voice(film.owner, film.id, "narrator", "v3", 7L), "FILM_ACTION_NOT_OFFERED");
        film.with(wished, wished.madeWith(), false, null);
        film.take(FilmTake.Kind.CUT, film.id, 2, FilmTake.Status.RUNNING, null, null);
        read();
        assertCode(() -> redo(film.line.id(), FilmActions.Redone.LINE, null, 1, 7L), "FILM_ACTION_NOT_OFFERED");
        verify(store, times(1)).changeShot(any(), any(), any(), any(), any());
    }

    @Test
    void aResumeMakesAVoiceTrackThatWentOutOfDateBeforeTheFilmWasFinishedAgain() {
        film.recipeVersion = 2;
        film.storyboard();
        film.shootAgreed = 500L;
        film.done(FilmTake.Kind.CLIP, film.first.id());
        film.done(FilmTake.Kind.CLIP, film.second.id());
        film.step(FilmTake.Kind.TRACK);
        film.step(FilmTake.Kind.JOIN);
        film.readAgain(film.line);
        read();

        actions.resume(film.owner, film.id, 500L);

        // Two clips at ten and two steps at fifty, then the price of what is left.
        verify(store).changeShoot(eq(film.id), eq(620L), eq(Films.NOW), eq(List.of(step(FilmTake.Kind.TRACK))),
                any());
        verifyNoInteractions(runs);
    }

    private FilmStore.Wish clipWish(FilmTake after, String direction, FilmTake picture) {
        return new FilmStore.Wish(after.id(), after.status(),
                new FilmTake.With(null, null, direction, null, List.of(picture.id())));
    }

    private void reshoot(long agreed, FilmActions.Retake... scenes) {
        actions.reshoot(film.owner, film.id, List.of(scenes), agreed);
    }

    @Test
    void aSceneAtItsSecondTryIsReallyShotAgainOnThePictureAndWithTheDirectionOfItsClipInUse() {
        finished();
        when(prices.clip(any(), anyBoolean())).thenReturn(200L);
        FilmTake picture = result(FilmTake.Kind.PICTURE, film.first.id());
        FilmTake second = film.shotAgain(film.first);
        second = film.with(second, new FilmTake.With(null, null, "slowly", null, List.of(picture.id())), false,
                null);
        read();

        assertCode(() -> reshoot(200, new FilmActions.Retake(film.first.id(), 1, null)), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> reshoot(200, new FilmActions.Retake(film.first.id(), null, null)),
                "FILM_ACTION_NOT_OFFERED");
        reshoot(200, new FilmActions.Retake(film.first.id(), 2, null));
        reshoot(200, new FilmActions.Retake(film.first.id(), 2, "  [x] faster "));
        reshoot(200, new FilmActions.Retake(film.first.id(), 2, " "));

        // Three clips at ten and four steps at fifty were spent on the shoot.
        verify(store).changeShoot(eq(film.id), eq(430L), eq(Films.NOW),
                eq(List.of(clipWish(second, "slowly", picture))), any());
        verify(store).changeShoot(eq(film.id), eq(430L), eq(Films.NOW),
                eq(List.of(clipWish(second, "faster", picture))), any());
        verify(store).changeShoot(eq(film.id), eq(430L), eq(Films.NOW),
                eq(List.of(clipWish(second, null, picture))), any());
        verify(store, never()).askAgain(any(), anyBoolean(), any(), any(), any());
    }

    @Test
    void aDirectionIsCutAtThreeHundredCharacters() {
        finished();
        when(prices.clip(any(), anyBoolean())).thenReturn(200L);
        read();

        reshoot(200, new FilmActions.Retake(film.first.id(), 1, "a".repeat(301)));

        verify(store).changeShoot(any(), anyLong(), any(), eq(List.of(clipWish(
                result(FilmTake.Kind.CLIP, film.first.id()), "a".repeat(300),
                result(FilmTake.Kind.PICTURE, film.first.id())))), any());
    }

    @Test
    void onePressOnTwoScenesAsksForBothAtOnePriceAndOneWrongSceneRefusesThePress() {
        finished();
        when(prices.clip(any(), anyBoolean())).thenReturn(200L);
        read();
        FilmActions.Retake first = new FilmActions.Retake(film.first.id(), 1, null);
        FilmActions.Retake second = new FilmActions.Retake(film.second.id(), 1, null);

        assertCode(() -> reshoot(400, first, new FilmActions.Retake(UUID.randomUUID(), 1, null)),
                "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> reshoot(400, first, first), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> reshoot(0), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> reshoot(200, first, second), "FILM_PRICE_CHANGED");
        when(credits.balance(film.owner)).thenReturn(399L);
        assertThatThrownBy(() -> reshoot(400, first, second)).isInstanceOf(InsufficientCreditsException.class);
        when(credits.balance(film.owner)).thenReturn(400L);
        doThrow(new ClipRegionBlockedException()).when(runs).requireClipRegion();
        assertThatThrownBy(() -> reshoot(400, first, second)).isInstanceOf(ClipRegionBlockedException.class);
        verify(store, never()).changeShoot(any(), anyLong(), any(), any(), any());

        org.mockito.Mockito.reset(runs);
        reshoot(400, first, second);
        verify(store).changeShoot(eq(film.id), eq(620L), eq(Films.NOW), eq(List.of(
                clipWish(result(FilmTake.Kind.CLIP, film.first.id()), null,
                        result(FilmTake.Kind.PICTURE, film.first.id())),
                clipWish(result(FilmTake.Kind.CLIP, film.second.id()), null,
                        result(FilmTake.Kind.PICTURE, film.second.id())))), any());
        verify(runner).advance(film.id);
    }

    @Test
    void aSceneBeingShotIsRefusedAnotherOneIsNotAndNoneWhileTheFilmIsPutTogether() {
        finished();
        when(prices.clip(any(), anyBoolean())).thenReturn(200L);
        when(prices.remaining(any(), eq(true), anyBoolean())).thenReturn(200L);
        FilmTake running = film.take(FilmTake.Kind.CLIP, film.first.id(), 2, FilmTake.Status.RUNNING, null, null);
        read();

        assertCode(() -> reshoot(200, new FilmActions.Retake(film.first.id(), 2, null)), "FILM_ITEM_RUNNING");
        reshoot(200, new FilmActions.Retake(film.second.id(), 1, null));
        // What was spent, the clip under way and the new one.
        verify(store).changeShoot(eq(film.id), eq(620L), any(), any(), any());

        film.takes.remove(running);
        film.wished(FilmTake.Kind.CUT, film.id);
        read();
        assertCode(() -> reshoot(200, new FilmActions.Retake(film.second.id(), 1, null)),
                "FILM_ACTION_NOT_OFFERED");
    }

    private void preview(UUID scene, String change, Integer after, long agreed) {
        actions.preview(film.owner, film.id, scene, change, after, agreed);
    }

    private void assertChangeMissing(Runnable press) {
        assertThatThrownBy(press::run).isInstanceOfSatisfying(UnprocessableEntityException.class,
                refused -> assertThat(refused.getCode()).isEqualTo("FILM_LOOK_MISSING"));
    }

    @Test
    void aChangeOfAShotSceneAsksForOnePreviewAtThePriceOfAPictureAndForNoClip() {
        finished();
        FilmTake picture = result(FilmTake.Kind.PICTURE, film.first.id());
        read();

        assertCode(() -> preview(film.first.id(), "a red coat", 1, 8L), "FILM_PRICE_CHANGED");
        assertCode(() -> preview(film.first.id(), "a red coat", 0, 7L), "FILM_ACTION_NOT_OFFERED");
        when(credits.balance(film.owner)).thenReturn(6L);
        assertThatThrownBy(() -> preview(film.first.id(), "a red coat", 1, 7L))
                .isInstanceOf(InsufficientCreditsException.class);
        when(credits.balance(film.owner)).thenReturn(7L);
        verify(store, never()).changeShot(any(), any(), any(), any(), any());

        preview(film.first.id(), "  [x] a red   coat ", 1, 7L);
        preview(film.first.id(), "a".repeat(301), 1, 7L);

        // Sixty were spent on the storyboard.
        verify(store).changeShot(eq(film.id), eq(67L), eq(Films.NOW), eq(List.of(new FilmStore.Wish(picture.id(),
                FilmTake.Status.SUCCEEDED, Films.tried("a red coat")))), any());
        verify(store).changeShot(eq(film.id), eq(67L), eq(Films.NOW), eq(List.of(new FilmStore.Wish(picture.id(),
                FilmTake.Status.SUCCEEDED, Films.tried("a".repeat(300))))), any());
        verify(store, never()).changeShoot(any(), anyLong(), any(), any(), any());
        verifyNoInteractions(runs);
    }

    @Test
    void aChangeIsRefusedWithoutWordsForAnUnknownSceneAndWhileTheSceneOrTheFilmIsMade() {
        film.storyboard();
        read();
        assertCode(() -> preview(film.first.id(), "a red coat", 1, 7L), "FILM_ACTION_NOT_OFFERED");
        film.takes.clear();
        finished();
        read();
        assertCode(() -> preview(UUID.randomUUID(), "a red coat", 1, 7L), "FILM_ACTION_NOT_OFFERED");
        assertChangeMissing(() -> preview(film.first.id(), " [x] ", 1, 7L));
        assertChangeMissing(() -> preview(film.first.id(), null, 1, 7L));

        FilmTake clip = film.take(FilmTake.Kind.CLIP, film.first.id(), 2, FilmTake.Status.RUNNING, null, null);
        read();
        assertCode(() -> preview(film.first.id(), "a red coat", 1, 7L), "FILM_ITEM_RUNNING");
        film.takes.remove(clip);
        FilmTake drawing = film.with(
                film.take(FilmTake.Kind.PICTURE, film.first.id(), 2, FilmTake.Status.RUNNING, null, null),
                Films.tried("a red coat"), false, null);
        read();
        assertCode(() -> preview(film.first.id(), "a hat", 2, 7L), "FILM_ITEM_RUNNING");
        film.takes.remove(drawing);
        film.wished(FilmTake.Kind.CUT, film.id);
        read();
        assertCode(() -> preview(film.first.id(), "a red coat", 1, 7L), "FILM_ACTION_NOT_OFFERED");

        verify(store, never()).changeShot(any(), any(), any(), any(), any());
        verifyNoInteractions(runner);
    }

    @Test
    void ofTwoChangesDecidedOnOneReadingTheSecondFindsThePictureBeingDrawn() {
        finished();
        Film.Content before = film.content();
        film.with(result(FilmTake.Kind.PICTURE, film.first.id()), null, true, Films.tried("a red coat"));
        when(films.get(film.owner, film.id)).thenReturn(before, film.content());
        when(store.changeShot(any(), any(), any(), any(), any())).thenReturn(false);

        assertCode(() -> preview(film.first.id(), "a red coat", 1, 7L), "FILM_ITEM_RUNNING");

        verify(store, times(1)).changeShot(any(), any(), any(), any(), any());
        verifyNoInteractions(runner);
    }

    private static FilmActions.Retake from(Film.Scene scene, int after, UUID preview) {
        return new FilmActions.Retake(scene.id(), after, null, preview);
    }

    @Test
    void aSceneIsShotFromItsPresentPreviewOnlyAndAPlainOneKeepsThePictureInUse() {
        finished();
        when(prices.clip(any(), anyBoolean())).thenReturn(200L);
        FilmTake opened = result(FilmTake.Kind.PICTURE, film.first.id());
        FilmTake clip = result(FilmTake.Kind.CLIP, film.first.id());
        FilmTake replaced = film.preview(film.first, "a red coat");
        FilmTake present = film.preview(film.first, "a green coat");
        read();

        assertCode(() -> reshoot(200, from(film.first, 1, replaced.id())), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> reshoot(200, from(film.first, 1, opened.id())), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> reshoot(200, from(film.second, 1, present.id())), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> reshoot(200, from(film.first, 0, present.id())), "FILM_ACTION_NOT_OFFERED");
        verify(store, never()).changeShoot(any(), anyLong(), any(), any(), any());
        reshoot(200, from(film.first, 1, present.id()));
        reshoot(200, new FilmActions.Retake(film.first.id(), 1, null));

        // Two clips at ten and four steps at fifty were spent on the shoot.
        verify(store).changeShoot(eq(film.id), eq(420L), eq(Films.NOW),
                eq(List.of(clipWish(clip, null, present))), any());
        verify(store).changeShoot(eq(film.id), eq(420L), eq(Films.NOW),
                eq(List.of(clipWish(clip, null, opened))), any());

        film.with(film.take(FilmTake.Kind.PICTURE, film.first.id(), 4, FilmTake.Status.RUNNING, null, null),
                Films.tried("a hat"), false, null);
        read();
        assertCode(() -> reshoot(200, from(film.first, 1, present.id())), "FILM_ITEM_RUNNING");
    }

    @Test
    void aLookAfterTheShootAsksForTheSheetAndOnePreviewOfEachSceneAtOnePriceAndForNoClip() {
        finished();
        for (int scene = 0; scene < 3; scene++) {
            Film.Scene more = film.scene(5);
            film.done(FilmTake.Kind.PICTURE, more.id());
            film.done(FilmTake.Kind.CLIP, more.id());
        }
        read();
        List<FilmStore.Wish> wishes = new ArrayList<>(
                List.of(new FilmStore.Wish(result(FilmTake.Kind.CHARACTER, film.girl.id()).id(),
                        FilmTake.Status.SUCCEEDED, new FilmTake.With(null, null, "a red dress"))));
        film.content().scenes().forEach(scene -> wishes.add(new FilmStore.Wish(
                result(FilmTake.Kind.PICTURE, scene.id()).id(), FilmTake.Status.SUCCEEDED,
                Films.tried("a red dress"))));
        assertThat(wishes).hasSize(6);

        assertCode(() -> look("a red dress", 1, 41L), "FILM_PRICE_CHANGED");
        assertChangeMissing(() -> look(" ", 1, 42L));
        assertCode(() -> look("a red dress", 0, 42L), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> actions.look(film.owner, film.id, null, "at dusk", null, 35L), "FILM_ACTION_NOT_OFFERED");
        look("a red dress", 1, 42L);

        // Ninety were spent on the storyboard.
        verify(store).changeShot(eq(film.id), eq(132L), eq(Films.NOW), eq(wishes), any());
        verify(store, never()).changeShoot(any(), anyLong(), any(), any(), any());
        verifyNoInteractions(runs);

        film.take(FilmTake.Kind.CLIP, film.second.id(), 2, FilmTake.Status.RUNNING, null, null);
        read();
        assertCode(() -> look("a red dress", 1, 42L), "FILM_ITEM_RUNNING");
    }

    private void look(String change, int after, long agreed) {
        actions.look(film.owner, film.id, film.girl.id(), change, after, agreed);
    }

    @Test
    void aFilmThatStoppedAtItsMixAgreesToTheClipAndToTheJoinItWillMakeOutOfDate() {
        film.recipeVersion = 2;
        film.storyboard();
        film.shootAgreed = 1000L;
        film.done(FilmTake.Kind.CLIP, film.first.id());
        film.done(FilmTake.Kind.CLIP, film.second.id());
        film.step(FilmTake.Kind.TRACK);
        film.step(FilmTake.Kind.JOIN);
        film.failed(FilmTake.Kind.MIX, film.id, 1, "run_timeout", true, false);
        when(prices.clip(any(), anyBoolean())).thenReturn(200L);
        read();

        reshoot(200, new FilmActions.Retake(film.first.id(), 1, null));

        // 120 spent, 500 left, the clip at 200 and the join at 7.
        verify(store).changeShoot(eq(film.id), eq(827L), eq(Films.NOW), any(), any());

        film.take(FilmTake.Kind.CLIP, film.first.id(), 2, FilmTake.Status.RUNNING, null, null);
        read();
        assertCode(() -> actions.resume(film.owner, film.id, 500L), "FILM_ACTION_NOT_OFFERED");
    }

    @Test
    void aMadeClipOfTheSceneIsPutInUseForNothingAndEveryOtherOneIsRefused() {
        finished();
        when(store.choose(any(), any(), any(), any())).thenReturn(true);
        FilmTake first = result(FilmTake.Kind.CLIP, film.first.id());
        FilmTake other = result(FilmTake.Kind.CLIP, film.second.id());
        film.shotAgain(film.first);
        FilmTake failed = film.failed(FilmTake.Kind.CLIP, film.first.id(), 3, "run_timeout", true, false);
        read();

        assertCode(() -> actions.choose(film.owner, film.id, film.first.id(), other.id()),
                "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> actions.choose(film.owner, film.id, film.first.id(), failed.id()),
                "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> actions.choose(film.owner, film.id, film.first.id(), null), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> actions.choose(film.owner, film.id, UUID.randomUUID(), first.id()),
                "FILM_ACTION_NOT_OFFERED");
        actions.choose(film.owner, film.id, film.first.id(), first.id());

        verify(store).choose(eq(film.id), eq(first.id()), eq(Films.NOW), any());
        verifyNoInteractions(runner, runs, credits);

        film.wished(FilmTake.Kind.JOIN, film.id);
        read();
        assertCode(() -> actions.choose(film.owner, film.id, film.first.id(), first.id()),
                "FILM_ACTION_NOT_OFFERED");
    }

    @Test
    void resumeOfAFailedScriptCostsNothingAndOfAFinishedFilmIsNotOffered() {
        film.scriptState = Film.ScriptState.FAILED;
        read();
        when(store.rewriteCounted(eq(film.owner), eq(film.id), any(), eq(2), eq(20), any()))
                .thenReturn(FilmStore.ScriptStart.STARTED);
        actions.resume(film.owner, film.id, 0L);
        verify(runner).write(film.id);

        film.scriptState = Film.ScriptState.WRITTEN;
        film.storyboard();
        film.shootAgreed = 1000L;
        film.done(FilmTake.Kind.CLIP, film.first.id());
        film.done(FilmTake.Kind.CLIP, film.second.id());
        film.done(FilmTake.Kind.TRACK, film.id);
        film.done(FilmTake.Kind.CUT, film.id);
        read();
        assertCode(() -> actions.resume(film.owner, film.id, 0L), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> actions.storyboard(film.owner, film.id, 0L), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> actions.shoot(film.owner, film.id, 0L), "FILM_ACTION_NOT_OFFERED");
    }

    /** A finished film with a card in the yard. */
    private Film.Scene finishedWithACard() {
        Film.Scene card = film.card(3, "Nửa đêm.");
        film.done(FilmTake.Kind.PICTURE, card.id());
        finished();
        when(prices.clip(any(), anyBoolean())).thenReturn(200L);
        return card;
    }

    private void assertNothingStoredOrStarted() {
        verify(store, never()).changeShot(any(), any(), any(), any(), any());
        verify(store, never()).changeShoot(any(), anyLong(), any(), any(), any());
        verify(store, never()).askAgain(any(), anyBoolean(), any(), any(), any());
        verifyNoInteractions(runs, runner);
    }

    @Test
    void aCardOfAFinishedFilmIsNeitherShotNorChangedNorDrawnAgainAndNothingIsPaid() {
        Film.Scene card = finishedWithACard();
        read();

        for (int tries = 0; tries <= 1; tries++) {
            int after = tries;
            assertCode(() -> reshoot(200, new FilmActions.Retake(card.id(), after, null)),
                    "FILM_ACTION_NOT_OFFERED");
            assertCode(() -> reshoot(400, new FilmActions.Retake(film.first.id(), 1, null),
                    new FilmActions.Retake(card.id(), after, null)), "FILM_ACTION_NOT_OFFERED");
            assertCode(() -> preview(card.id(), "a red moon", after, 7L), "FILM_ACTION_NOT_OFFERED");
        }
        assertCode(() -> redo(card.id(), FilmActions.Redone.PICTURE, null, 1, 7L), "FILM_ACTION_NOT_OFFERED");

        assertNothingStoredOrStarted();
    }

    @Test
    void aCardIsNotShotWhileTheFilmIsShot() {
        Film.Scene card = film.card(3, "Nửa đêm.");
        film.storyboard();
        film.done(FilmTake.Kind.PICTURE, card.id());
        film.shootAgreed = 1000L;
        film.failed(FilmTake.Kind.CLIP, film.first.id(), 1, "run_timeout", true, false);
        when(prices.clip(any(), anyBoolean())).thenReturn(200L);
        read();

        assertCode(() -> reshoot(200, new FilmActions.Retake(card.id(), 0, null)), "FILM_ACTION_NOT_OFFERED");

        assertNothingStoredOrStarted();
    }

    @Test
    void anotherLookOfAPlaceAfterTheShootLeavesTheCardsOut() {
        finishedWithACard();
        read();
        FilmTake place = result(FilmTake.Kind.PLACE, film.yard.id());

        assertCode(() -> actions.look(film.owner, film.id, film.yard.id(), "snow", 1, 28L), "FILM_PRICE_CHANGED");
        actions.look(film.owner, film.id, film.yard.id(), "snow", 1, 21L);

        // Seventy were spent on the storyboard.
        verify(store).changeShot(eq(film.id), eq(91L), eq(Films.NOW), eq(List.of(
                new FilmStore.Wish(place.id(), FilmTake.Status.SUCCEEDED, new FilmTake.With(null, null, "snow")),
                new FilmStore.Wish(result(FilmTake.Kind.PICTURE, film.first.id()).id(), FilmTake.Status.SUCCEEDED,
                        Films.tried("snow")),
                new FilmStore.Wish(result(FilmTake.Kind.PICTURE, film.second.id()).id(), FilmTake.Status.SUCCEEDED,
                        Films.tried("snow")))), any());
    }

    /** Its new picture could reach no part of the film. */
    @Test
    void aPlaceThatOnlyCardsShowGetsNoOtherLookAfterTheShoot() {
        Film.Place river = film.place("river");
        film.done(FilmTake.Kind.PLACE, river.id());
        film.done(FilmTake.Kind.PICTURE, film.card(river, 3, "Nửa đêm.").id());
        finished();
        read();

        assertCode(() -> actions.look(film.owner, film.id, river.id(), "snow", 1, 7L), "FILM_ACTION_NOT_OFFERED");

        assertNothingStoredOrStarted();
    }

    @Test
    void aCardIsRedrawnForThePriceOfItsPictureWhileAStoppedShootRestsBeforeTheJoin() {
        Film.Scene card = film.card(3, "Nửa đêm.");
        film.recipeVersion = 2;
        film.storyboard();
        film.done(FilmTake.Kind.PICTURE, card.id());
        FilmTake drawn = result(FilmTake.Kind.PICTURE, card.id());
        film.shootAgreed = 1000L;
        film.done(FilmTake.Kind.CLIP, film.first.id());
        film.done(FilmTake.Kind.CLIP, film.second.id());
        film.step(FilmTake.Kind.TRACK);
        film.failed(FilmTake.Kind.JOIN, film.id, 1, "run_timeout", true, false);
        when(store.changeShot(any(), any(), any(), any(), any())).thenReturn(true);
        when(prices.remaining(any(), eq(false), anyBoolean())).thenReturn(0L);
        read();

        redo(card.id(), FilmActions.Redone.PICTURE, "a red moon", 1, 7L);

        // Seventy were spent on the storyboard; the total of the shoot stays.
        verify(store).changeShot(eq(film.id), eq(77L), eq(Films.NOW), eq(List.of(new FilmStore.Wish(drawn.id(),
                FilmTake.Status.SUCCEEDED, new FilmTake.With(null, null, "a red moon")))), any());
        verify(store, never()).changeShoot(any(), anyLong(), any(), any(), any());
        verifyNoInteractions(runs);
    }

    /** A whole storyboard with a card, not shot. */
    private Film.Scene boardWithACard() {
        Film.Scene card = film.card(3, "Nửa đêm.");
        film.done(FilmTake.Kind.PICTURE, card.id());
        film.storyboard();
        when(store.rewriteCard(any(), any(), any(), any(), any())).thenReturn(true);
        return card;
    }

    /** The film as it is, with other words on its card. */
    private Film.Content withWords(Film.Scene card, String words) {
        Film.Content now = film.content();
        List<Film.Scene> scenes = now.scenes().stream().map(scene -> !scene.id().equals(card.id()) ? scene
                : new Film.Scene(scene.id(), scene.position(), scene.placeId(), scene.seconds(), scene.timeOfDay(),
                        scene.summary(), scene.picture(), scene.motion(), scene.characterIds(), words)).toList();
        return new Film.Content(now.film(), now.characters(), now.places(), scenes, now.lines(), now.takes());
    }

    private void write(Film.Scene card, String words) {
        actions.rewriteCard(film.owner, film.id, card.id(), words);
    }

    @Test
    void theWordsOfACardAreStoredAsTheFilmWillShowThemForNothingAndStartNothing() {
        Film.Scene card = boardWithACard();
        film.take(FilmTake.Kind.PICTURE, film.first.id(), 2, FilmTake.Status.RUNNING, null, null);
        read();

        write(card, "  {Sáng}  hôm sau 🌅 ");

        verify(store).rewriteCard(eq(film.id), eq(card.id()), eq("Sáng hôm sau"), eq(Films.NOW), any());
        verifyNoMoreInteractions(store);
        verifyNoInteractions(prices, credits, runs, runner);
    }

    @Test
    void theSameWordsOfACardStoreNothing() {
        Film.Scene card = boardWithACard();
        read();

        for (String same : List.of("Nửa đêm.", "  Nửa   đêm. ", Normalizer.normalize("Nửa đêm.", Form.NFD))) {
            write(card, same);
        }
        verify(store, never()).rewriteCard(any(), any(), any(), any(), any());

        write(card, "nửa đêm.");
        verify(store).rewriteCard(eq(film.id), eq(card.id()), eq("nửa đêm."), eq(Films.NOW), any());
    }

    @Test
    void aTextACardCannotShowIsRefusedWithItsRuleAndWithoutItsWords() {
        Film.Scene card = boardWithACard();
        read();
        Map<String, String> refusals = new LinkedHashMap<>();
        refusals.put("Sông\nnúi", "film.card.oneLine");
        refusals.put("🌅 …", "film.card.word");
        refusals.put(" ", "film.card.word");
        refusals.put(null, "film.card.word");
        refusals.put("ế".repeat(61), "film.card.length [60]");
        refusals.put("Sông 日本", "film.card.characters");

        refusals.forEach((words, message) -> assertThatThrownBy(() -> write(card, words))
                .isInstanceOfSatisfying(UnprocessableEntityException.class, refused -> {
                    assertThat(refused.getCode()).isEqualTo("FILM_CARD_TEXT");
                    assertThat(refused.getMessage()).isEqualTo(message);
                }));

        verify(store, never()).rewriteCard(any(), any(), any(), any(), any());
    }

    @Test
    void theWordsOfACastSceneOfAnUnmadeStoryboardAndOfAShotFilmAreNotChanged() {
        Film.Scene card = boardWithACard();
        read();
        assertCode(() -> write(film.first, "Sáng hôm sau"), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> actions.rewriteCard(film.owner, film.id, UUID.randomUUID(), "Sáng hôm sau"),
                "FILM_ACTION_NOT_OFFERED");

        Film.Scene added = film.scene(5);
        read();
        assertCode(() -> write(card, "Sáng hôm sau"), "FILM_ACTION_NOT_OFFERED");

        film.done(FilmTake.Kind.PICTURE, added.id());
        film.shootAgreed = 500L;
        read();
        assertCode(() -> write(card, "Sáng hôm sau"), "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> write(card, "Nửa đêm."), "FILM_ACTION_NOT_OFFERED");

        verify(store, never()).rewriteCard(any(), any(), any(), any(), any());
    }

    @Test
    void wordsForACardThatFindTheFilmChangedAreDecidedOnTheFilmOfNow() {
        Film.Scene card = boardWithACard();
        Film.Content before = film.content();
        Film.Content other = withWords(card, "Ba năm sau");
        film.shootAgreed = 500L;
        Film.Content shot = film.content();

        when(films.get(film.owner, film.id)).thenReturn(before, other);
        when(store.rewriteCard(any(), any(), any(), any(), any())).thenReturn(false, true);
        write(card, "Sáng hôm sau");
        verify(store, times(2)).rewriteCard(eq(film.id), eq(card.id()), eq("Sáng hôm sau"), eq(Films.NOW), any());

        when(films.get(film.owner, film.id)).thenReturn(before, shot);
        when(store.rewriteCard(any(), any(), any(), any(), any())).thenReturn(false);
        assertCode(() -> write(card, "Một năm sau"), "FILM_ACTION_NOT_OFFERED");
        verify(store).rewriteCard(eq(film.id), eq(card.id()), eq("Một năm sau"), eq(Films.NOW), any());
    }

    @Test
    void aShootWhoseCardGotOtherWordsMeanwhileDoesNotStart() {
        Film.Scene card = boardWithACard();
        Film.Content before = film.content();
        Film.Content rewritten = withWords(card, "Sáng hôm sau");
        when(films.get(film.owner, film.id)).thenReturn(before, rewritten);
        when(store.markShootStarted(any(), any(), anyLong(), any(), any())).thenReturn(false, true);

        assertThatThrownBy(() -> actions.shoot(film.owner, film.id, 500L))
                .isInstanceOfSatisfying(ConflictException.class, refused -> {
                    assertThat(refused.getCode()).isEqualTo("FILM_BUSY");
                    assertThat(refused.getDetail().code()).isEqualTo("film.card.changed");
                });

        verify(store).markShootStarted(any(), any(), anyLong(), any(), any());
        verifyNoInteractions(runner);
    }

    @Test
    void aShootThatFindsAnotherChangeStillDecidesAgain() {
        boardWithACard();
        read();
        when(store.markShootStarted(any(), any(), anyLong(), any(), any())).thenReturn(false, true);

        actions.shoot(film.owner, film.id, 500L);

        verify(store, times(2)).markShootStarted(any(), any(), anyLong(), any(), any());
        verify(runner).advance(film.id);
    }

    @Test
    void aShootStartedElsewhereWithOtherWordsIsJoined() {
        Film.Scene card = boardWithACard();
        Film.Content before = film.content();
        film.shootAgreed = 500L;
        Film.Content started = withWords(card, "Sáng hôm sau");
        when(films.get(film.owner, film.id)).thenReturn(before, started);
        when(store.markShootStarted(any(), any(), anyLong(), any(), any())).thenReturn(false);

        actions.shoot(film.owner, film.id, 500L);

        verify(store).markShootStarted(any(), any(), anyLong(), any(), any());
        verifyNoInteractions(runner);
    }
}
