package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.workflow.api.SystemRunRequest;
import com.flowcortex.workflow.api.SystemRuns;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
    void aRebuildIsPricedByItsStepsOutOfDateAndNothingElseOfAFinishedFilmIsLeft() {
        when(runs.quote(any(), any())).thenReturn(new WorkflowEstimateView(50, true, List.of()));
        film.recipeVersion = 2;
        film.finished();
        assertThat(prices.rebuild(film.content(), true)).isZero();

        film.readAgain(film.line);
        assertThat(prices.rebuild(film.content(), true)).as("a new line").isEqualTo(150);
        assertThat(prices.remaining(film.content(), true, true)).as("nobody asked for it yet").isZero();
        film.readAgain(film.line);
        assertThat(prices.rebuild(film.content(), true)).as("the same line again").isEqualTo(150);
        film.take(FilmTake.Kind.CLIP, film.first.id(), 2, FilmTake.Status.SUCCEEDED, 10L, null);
        assertThat(prices.rebuild(film.content(), true)).as("a line and a clip").isEqualTo(200);

        for (FilmSituation.Item step : FilmSituation.toBuild(film.content())) {
            film.wished(step.kind(), film.id);
        }
        assertThat(prices.remaining(film.content(), true, true)).as("asked for").isEqualTo(200);
        film.step(FilmTake.Kind.TRACK);
        assertThat(prices.remaining(film.content(), true, true)).as("one step made").isEqualTo(150);
    }

    @Test
    void aFilmOfTheFirstRecipeIsRebuiltInItsTwoSteps() {
        when(runs.quote(any(), any())).thenReturn(new WorkflowEstimateView(50, true, List.of()));
        film.finished();
        film.readAgain(film.line);

        assertThat(prices.rebuild(film.content(), true)).isEqualTo(100);
    }

    @Test
    void anUnfinishedFilmStillPaysForAVoiceTrackThatWentOutOfDate() {
        when(runs.quote(any(), any())).thenReturn(new WorkflowEstimateView(50, true, List.of()));
        film.recipeVersion = 2;
        film.storyboard();
        film.done(FilmTake.Kind.CLIP, film.first.id());
        film.done(FilmTake.Kind.CLIP, film.second.id());
        film.step(FilmTake.Kind.TRACK);
        film.step(FilmTake.Kind.JOIN);
        assertThat(prices.remaining(film.content(), true, true)).isEqualTo(100);

        film.readAgain(film.line);

        assertThat(prices.remaining(film.content(), true, true)).isEqualTo(150);
    }

    @Test
    void aFilmIsPricedWithTheModelsItWasStartedWithWhateverTheDefaultsAreNow() {
        when(runs.quote(any(), any())).thenReturn(new WorkflowEstimateView(5, true, List.of()));
        film.models = new Film.Models("older-image", "older-clip", "480p", "older-voice");

        prices.remaining(film.content(), false, true);
        prices.shoot(film.content(), true);

        ArgumentCaptor<SystemRunRequest> requests = ArgumentCaptor.forClass(SystemRunRequest.class);
        verify(runs, atLeastOnce()).quote(any(), requests.capture());
        assertThat(requests.getAllValues()).flatExtracting(SystemRunRequest::steps)
                .filteredOn(step -> List.of("image.gen", "generate_speech", "generate_video").contains(step.type()))
                .isNotEmpty()
                .allSatisfy(step -> assertThat(step.config()).contains("older-"));
    }

    /**
     * A clip costs 100, or 200 at any other resolution than 480p; a picture 3 and one more for each of its reference
     * pictures; everything else 2. A run with a step of {@code type} has no complete price.
     */
    private void quotesWithout(String type) {
        doAnswer(call -> {
            SystemRunRequest request = call.getArgument(1);
            SystemRunRequest.Step step = request.steps().getFirst();
            long credits = switch (step.type()) {
                case "generate_video" -> step.config().contains("\"resolution\":\"480p\"") ? 100 : 200;
                case "image.gen" -> 3 + request.sources().size();
                default -> 2;
            };
            return new WorkflowEstimateView(credits, !step.type().equals(type), List.of());
        }).when(runs).quote(any(), any());
    }

    private static final Film.Models AT_480 = new Film.Models("image", "clip", "480p", "voice");

    @Test
    void theEstimateAddsUpEveryStepOfAUsualAndOfTheLargestStoryboardAndPricesASecondAtTheFilmsResolution() {
        quotesWithout("none");

        // Usual: 6 sheets and places at 3, 12 pictures of three references at 6, 14 lines at 2.
        // Largest: 14 sheets and places at 3, 21 pictures of seven references at 10, 40 lines at 2.
        // A second: a sixth of a clip at 100, rounded up.
        assertThat(prices.estimate(film.owner, AT_480)).isEqualTo(new FilmPrices.Estimate(118L, 332L, 17L));
    }

    @ParameterizedTest
    @ValueSource(strings = {"image.gen", "generate_speech"})
    void aStoryboardStepWithoutAPriceLeavesNoStoryboardPriceAndTheSecondKeepsIts(String type) {
        quotesWithout(type);

        assertThat(prices.estimate(film.owner, AT_480)).isEqualTo(new FilmPrices.Estimate(null, null, 17L));
        assertThat(prices.remaining(film.content(), false, true)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"generate_video", "timeline_audio", "concat_video", "compose_dub", "caption_burn"})
    void aShootWithOnePartWithoutAPriceHasNone(String type) {
        quotesWithout(type);
        film.recipeVersion = 2;
        film.storyboard();

        assertThat(prices.shoot(film.content(), true)).isEqualTo(new FilmPrices.ShootPrice(null, null));
        assertThat(prices.remaining(film.content(), true, true)).isNull();
    }

    @Test
    void aModelWithoutARateHasNoPriceUntilItHasOne() {
        quotesWithout("generate_video");
        assertThat(prices.clip(film.content().film(), false)).isNull();
        assertThat(prices.estimate(film.owner, AT_480)).isEqualTo(new FilmPrices.Estimate(118L, 332L, null));

        quotesWithout("none");
        assertThat(prices.clip(film.content().film(), false)).as("at 720p").isEqualTo(200L);
    }

    @Test
    void aPartlyShotFilmIsPricedForTheClipsLeftAndTheFinishing() {
        quotesWithout("none");
        film.models = AT_480;
        film.recipeVersion = 2;
        film.storyboard();
        film.shootAgreed = 2000L;
        for (int position = 3; position <= 12; position++) {
            film.done(FilmTake.Kind.PICTURE, film.scene(5).id());
        }
        assertThat(prices.shoot(film.content(), true)).isEqualTo(new FilmPrices.ShootPrice(1200L, 8L));

        film.content().scenes().stream().limit(7).forEach(scene -> film.done(FilmTake.Kind.CLIP, scene.id()));

        assertThat(prices.shoot(film.content(), true)).isEqualTo(new FilmPrices.ShootPrice(500L, 8L));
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

    @Test
    void aCardCostsItsPictureAndNothingOfTheShoot() {
        when(runs.quote(any(), any())).thenReturn(new WorkflowEstimateView(5, true, List.of()));
        film.recipeVersion = 2;
        for (int position = 3; position <= 11; position++) {
            film.scene(5);
        }
        assertThat(prices.shoot(film.content(), true)).isEqualTo(new FilmPrices.ShootPrice(55L, 20L));
        long board = prices.remaining(film.content(), false, true);

        film.card(3, "Nửa đêm.");

        assertThat(film.content().scenes()).hasSize(12);
        assertThat(prices.shoot(film.content(), true)).isEqualTo(new FilmPrices.ShootPrice(55L, 20L));
        assertThat(prices.remaining(film.content(), false, true)).isEqualTo(board + 5);
    }
}
