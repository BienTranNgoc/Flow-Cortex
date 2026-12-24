package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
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
            new FilmViews(mock(AssetFiles.class), prices, Clock.systemUTC()), runs, credits, runner,
            Clock.systemUTC());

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
    void resumeTakesTheNextTryOfTheFailedItemAtANewlyAgreedPrice() {
        FilmTake failed = film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 1, FilmTake.Status.FAILED, 7L, null);
        read();

        actions.resume(film.owner, film.id, 100L);

        verify(store).retake(eq(film.id), eq(false), eq(107L), eq(failed), any());
        verify(runner).advance(film.id);
        verifyNoInteractions(runs);
    }

    @Test
    void resumeOfAFailedScriptCostsNothingAndOfAFinishedFilmIsNotOffered() {
        film.scriptState = Film.ScriptState.FAILED;
        read();
        when(store.rewriteScript(eq(film.id), any())).thenReturn(true);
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
