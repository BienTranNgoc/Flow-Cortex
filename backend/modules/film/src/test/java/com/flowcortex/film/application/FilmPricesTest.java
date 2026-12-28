package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.film.domain.Films;
import com.flowcortex.workflow.api.SystemRunRequest;
import com.flowcortex.workflow.api.SystemRuns;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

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

    /** The quotes asked for a film, without the one thing that may differ between the frames. */
    private List<String> asked(String style, String frame) {
        film.style = style;
        film.frame = frame;
        SystemRuns recorded = mock(SystemRuns.class);
        when(recorded.quote(any(), any())).thenReturn(new WorkflowEstimateView(5, true, List.of()));
        FilmPrices fresh = new FilmPrices(recorded, Clock.systemUTC());
        fresh.remaining(film.content(), false, true);
        fresh.shoot(film.content(), true);
        ArgumentCaptor<SystemRunRequest> requests = ArgumentCaptor.forClass(SystemRunRequest.class);
        verify(recorded, atLeastOnce()).quote(any(), requests.capture());
        return requests.getAllValues().stream()
                .map(request -> request.steps().toString().replace(frame, "frame"))
                .toList();
    }

    @Test
    void neitherStyleNorFrameChangesWhatIsPriced() {
        film.recipeVersion = 2;

        assertThat(asked("live", "9:16")).isNotEmpty();
        assertThat(asked("live", "9:16").stream().map(steps -> steps.replace("16:9", "frame")).toList())
                .isEqualTo(asked("3d", "16:9"));
    }

    @Test
    void theMembersPicturesChangeNoQuote() {
        film.recipeVersion = 2;
        List<String> words = asked("3d", "16:9");

        film.girlFrom = UUID.randomUUID();
        film.yardFrom = UUID.randomUUID();

        assertThat(asked("3d", "16:9")).isNotEmpty().isEqualTo(words);
    }

    @Test
    void theMembersOwnMusicChangesNoQuote() {
        film.recipeVersion = 2;
        List<String> without = asked("3d", "16:9");

        film.ownMusic = UUID.randomUUID();

        assertThat(asked("3d", "16:9")).anyMatch(steps -> steps.contains("compose_dub")).isEqualTo(without);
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
