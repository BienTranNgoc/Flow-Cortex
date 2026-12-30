package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.domain.ScriptRules;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.media.api.AssetFiles;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.SystemRunRequest;
import com.flowcortex.workflow.api.SystemRuns;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The longest film a script can make, 21 scenes of 8 seconds: 168 seconds pass every step from the join on. */
class LongestFilmTest {

    private static final int SECONDS = ScriptRules.MAX_SCENES * ScriptRules.MAX_SCENE_SECONDS;

    private final Films film = new Films();
    private final FilmStore store = mock(FilmStore.class);
    private final SystemRuns runs = mock(SystemRuns.class);
    private final FilmPrices prices = mock(FilmPrices.class);
    private final FilmService films = mock(FilmService.class);
    private final FilmRunner runner = mock(FilmRunner.class);
    private final Clock clock = Clock.fixed(Films.NOW, ZoneOffset.UTC);
    private final FilmProperties properties = new FilmProperties(true, "nano-banana-2-lite", "clip", "720p",
            "voice", List.of(), 3, 4, 2, 2, 20, true, 100);

    /** Every further scene drawn and shot; the test says how far the two first ones and the finishing are. */
    @BeforeEach
    void shot() {
        film.recipeVersion = ScriptRules.RECIPE_VERSION;
        IntStream.range(2, ScriptRules.MAX_SCENES).mapToObj(i -> film.scene(ScriptRules.MAX_SCENE_SECONDS))
                .forEach(scene -> {
                    film.done(FilmTake.Kind.PICTURE, scene.id());
                    film.done(FilmTake.Kind.CLIP, scene.id());
                });
        when(store.read(film.id)).thenAnswer(call -> Optional.of(content()));
        when(films.get(film.owner, film.id)).thenAnswer(call -> content());
        when(prices.remaining(any(), anyBoolean(), anyBoolean())).thenReturn(100L);
        when(prices.rebuild(any(), anyBoolean())).thenReturn(150L);
        when(store.changeShoot(any(), anyLong(), any(), any(), any())).thenReturn(true);
    }

    /** The film with 8 seconds in its two first scenes too. */
    private Film.Content content() {
        Film.Content stored = film.content();
        return new Film.Content(stored.film(), stored.characters(), stored.places(), stored.scenes().stream()
                .map(scene -> new Film.Scene(scene.id(), scene.position(), scene.placeId(),
                        ScriptRules.MAX_SCENE_SECONDS, scene.timeOfDay(), scene.summary(), scene.picture(),
                        scene.motion(), scene.characterIds()))
                .toList(), stored.lines(), stored.takes());
    }

    private void everySceneShot() {
        film.storyboard();
        film.shootAgreed = 1000L;
        film.done(FilmTake.Kind.CLIP, film.first.id());
        film.done(FilmTake.Kind.CLIP, film.second.id());
        film.done(FilmTake.Kind.TRACK, film.id);
    }

    private FilmActions actions() {
        return new FilmActions(films, store, new FilmViews(mock(AssetFiles.class), prices, runs, properties,
                FilmMusicTest.set(), mock(MediaJobs.class), "media", clock), runs, mock(CreditAccounts.class), runner,
                new FilmScripts(store, Limits.of(2, 20), clock), properties, clock);
    }

    @Test
    void twentyOneScenesAreDrivenToTheirJoinInOneRun() {
        everySceneShot();
        when(store.takeTurn(any(), any(), any(), anyInt(), any(), anyInt(), any()))
                .thenAnswer(call -> Optional.of(film.take(call.getArgument(1), call.getArgument(2),
                        call.getArgument(3), FilmTake.Status.STARTING, null, null).id()));
        when(runs.quote(eq(film.owner), any())).thenReturn(new WorkflowEstimateView(7, true, List.of()));
        RunView started = mock(RunView.class);
        when(started.id()).thenReturn(UUID.randomUUID());
        when(runs.start(any(), any(), anyLong(), any())).thenReturn(started);

        new FilmDriver(store, runs, prices, properties, mock(MediaJobs.class), FilmMusicTest.set(),
                mock(FilmHearing.class), clock).advance(film.id);

        ArgumentCaptor<SystemRunRequest> request = ArgumentCaptor.forClass(SystemRunRequest.class);
        verify(runs).start(eq(film.owner), request.capture(), eq(7L),
                eq("film:" + film.id + ":JOIN:" + film.id + ":1"));
        assertThat(request.getValue().sources()).hasSize(ScriptRules.MAX_SCENES);
        JsonNode config = JsonMapper.shared().readTree(request.getValue().steps().getFirst().config());
        assertThat(config.path("clipSeconds")).hasSize(ScriptRules.MAX_SCENES)
                .allSatisfy(seconds -> assertThat(seconds.asInt()).isEqualTo(ScriptRules.MAX_SCENE_SECONDS));
    }

    @Test
    void aFilmOfTheFullLengthThatStoppedAtItsJoinIsResumed() {
        everySceneShot();
        film.failed(FilmTake.Kind.JOIN, film.id, 1, "run_timeout", true, false);
        assertThat(content().scenes().stream().mapToInt(Film.Scene::seconds).sum()).isEqualTo(SECONDS);

        actions().resume(film.owner, film.id, 100L);

        verify(store).changeShoot(eq(film.id), anyLong(), any(), any(), any());
        verify(runner).advance(film.id);
    }

    @Test
    void aFinishedFilmOfTheFullLengthIsPutTogetherAgain() {
        film.finished();
        film.readAgain(film.line);

        // Four steps were made: the voice track, the join, the mix and the captions.
        actions().rebuild(film.owner, film.id, 4, 150L);

        verify(store).changeShoot(eq(film.id), anyLong(), any(), any(), any());
        verify(runner).advance(film.id);
    }
}
