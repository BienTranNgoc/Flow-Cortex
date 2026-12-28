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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.media.api.AssetFiles;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.workflow.api.ClipRegionBlockedException;
import com.flowcortex.workflow.api.SystemRuns;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Each press: what it refuses, what it records and that a repeat adds nothing. */
class FilmActionsTest {

    private final Films film = new Films();
    private final FilmService films = mock(FilmService.class);
    private final FilmStore store = mock(FilmStore.class);
    private final FilmPrices prices = mock(FilmPrices.class);
    private final SystemRuns runs = mock(SystemRuns.class);
    private final CreditAccounts credits = mock(CreditAccounts.class);
    private final FilmRunner runner = mock(FilmRunner.class);
    private final FilmActions actions = new FilmActions(films, store,
            new FilmViews(mock(AssetFiles.class), prices, runs, Clock.systemUTC()), runs, credits, runner,
            new FilmScripts(store, Limits.of(2, 20), Clock.systemUTC()), Clock.systemUTC());

    @BeforeEach
    void prices() {
        when(prices.remaining(any(), eq(false), anyBoolean())).thenReturn(100L);
        when(prices.remaining(any(), eq(true), anyBoolean())).thenReturn(500L);
        when(credits.enabled()).thenReturn(true);
        when(credits.balance(film.owner)).thenReturn(1000L);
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

        verify(store).agree(eq(film.id), eq(false), eq(100L), any());
        verify(runner).advance(film.id);
    }

    @Test
    void theShootPressChecksPriceBalanceAndRegionThenMarksOnce() {
        film.storyboard();
        read();

        assertCode(() -> actions.shoot(film.owner, film.id, 499L), "FILM_PRICE_CHANGED");
        when(credits.balance(film.owner)).thenReturn(499L);
        assertThatThrownBy(() -> actions.shoot(film.owner, film.id, 500L))
                .isInstanceOf(InsufficientCreditsException.class);
        when(credits.balance(film.owner)).thenReturn(500L);
        doThrow(new ClipRegionBlockedException()).when(runs).requireClipRegion();
        assertThatThrownBy(() -> actions.shoot(film.owner, film.id, 500L))
                .isInstanceOf(ClipRegionBlockedException.class);
        verify(store, never()).markShootStarted(any(), any(), anyLong(), any());

        org.mockito.Mockito.reset(runs);
        actions.shoot(film.owner, film.id, 500L);
        verify(store).markShootStarted(eq(film.owner), eq(film.id), eq(500L), any());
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
    void resumeAsksForTheNextTryOfEveryFailedItemAtANewlyAgreedPrice() {
        FilmTake sheet = film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 2, FilmTake.Status.FAILED, 7L, null);
        FilmTake place = film.take(FilmTake.Kind.PLACE, film.yard.id(), 2, FilmTake.Status.FAILED, 0L, null);
        film.done(FilmTake.Kind.LINE, film.line.id());
        film.done(FilmTake.Kind.LINE, film.told.id());
        read();

        actions.resume(film.owner, film.id, 100L);

        verify(store).askAgain(eq(film.id), eq(false), eq(127L), eq(List.of(sheet.id(), place.id())), any());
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
        List<UUID> scene = List.of(film.first.id());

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
        verify(store).askAgain(eq(film.id), eq(true), isNull(), eq(List.of(failed.id())), any());

        // The other scene is under way: a press for it adds nothing.
        actions.reshoot(film.owner, film.id, List.of(film.second.id()), 200L);
        verify(runner).advance(film.id);
    }

    @Test
    void aSceneMadeAtItsFirstTryAnUnknownOneAndAShootNotBegunAreNotOffered() {
        film.storyboard();
        read();
        assertCode(() -> actions.reshoot(film.owner, film.id, List.of(film.first.id()), 0L),
                "FILM_ACTION_NOT_OFFERED");

        film.shootAgreed = 1000L;
        film.done(FilmTake.Kind.CLIP, film.first.id());
        read();
        assertCode(() -> actions.reshoot(film.owner, film.id, List.of(film.first.id()), 0L),
                "FILM_ACTION_NOT_OFFERED");
        assertCode(() -> actions.reshoot(film.owner, film.id, List.of(UUID.randomUUID()), 0L),
                "FILM_ACTION_NOT_OFFERED");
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

        verify(store, never()).askAgain(any(), anyBoolean(), any(), any(), any());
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
}
