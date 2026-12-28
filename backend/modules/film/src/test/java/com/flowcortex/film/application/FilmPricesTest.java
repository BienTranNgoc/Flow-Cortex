package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.film.domain.Films;
import com.flowcortex.workflow.api.SystemRuns;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;

class FilmPricesTest {

    private final Films film = new Films();
    private final SystemRuns runs = mock(SystemRuns.class);
    private final FilmPrices prices = new FilmPrices(runs, Clock.systemUTC());

    @Test
    void eachDistinctRunIsAskedOnceAPass() {
        when(runs.quote(any(), any())).thenReturn(new WorkflowEstimateView(5, true, List.of()));

        // A sheet or place, a picture of one character, a line: three kinds of run for six items.
        assertThat(prices.remaining(film.content(), false, true)).isEqualTo(30);
        verify(runs, times(3)).quote(any(), any());

        prices.remaining(film.content(), false, true);
        verify(runs, times(6)).quote(any(), any());
    }

    @Test
    void theShootIsTheClipsTheVoiceTrackAndTheJoin() {
        when(runs.quote(any(), any())).thenReturn(new WorkflowEstimateView(5, true, List.of()));

        assertThat(prices.shoot(film.storyboard().content(), true))
                .isEqualTo(new FilmPrices.ShootPrice(10L, 10L));
        verify(runs, times(3)).quote(any(), any());
        assertThat(prices.remaining(film.content(), true, false)).isEqualTo(20);
        verify(runs, times(3)).quote(any(), any());
    }

    @Test
    void aFilmStartedNowIsPricedForFourFinishingRunsAndAnOlderOneForTwo() {
        when(runs.quote(any(), any())).thenReturn(new WorkflowEstimateView(5, true, List.of()));
        film.storyboard();
        assertThat(prices.shoot(film.content(), false).finish()).isEqualTo(10);

        film.recipeVersion = 2;

        assertThat(prices.shoot(film.content(), false))
                .isEqualTo(new FilmPrices.ShootPrice(10L, 20L));
    }
}
