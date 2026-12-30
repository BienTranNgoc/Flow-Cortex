package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.workflow.api.SystemRunRequest;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What is asked for a change tried on a shot scene, and for the clip shot from it. */
class SceneChangeRequestsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Films film = new Films().finished();
    private final Item picture = new Item(FilmTake.Kind.PICTURE, film.first.id());
    private final Item clip = new Item(FilmTake.Kind.CLIP, film.first.id());

    private SystemRunRequest request(Item item, FilmTake take) {
        return FilmRunRequests.of(film.content(), item, take.id(), List.of(), null);
    }

    private static JsonNode config(SystemRunRequest request) {
        return JSON.readTree(request.steps().getFirst().config());
    }

    @Test
    void aPreviewKeepsTheModelAndTheShapeOfItsPictureAndTellsNoEarlierChange() {
        FilmTake drawn = film.with(FilmSituation.newest(film.content(), picture).orElseThrow(),
                new FilmTake.With(null, null, "add a moon", "at dusk", null), false, null);
        SystemRunRequest first = request(picture, drawn);
        assertThat(config(first).path("prompt").asString()).contains("<<<add a moon>>>", "<<<at dusk>>>");
        film.preview(film.first, "a green hat");

        SystemRunRequest preview = request(picture, film.preview(film.first, "a red coat"));

        assertThat(config(preview).path("model").asString()).isEqualTo("nano-banana-2-lite")
                .isEqualTo(config(first).path("model").asString());
        assertThat(config(preview).path("aspectRatio")).isEqualTo(config(first).path("aspectRatio"));
        assertThat(config(preview).path("prompt").asString()).containsOnlyOnce("<<<").contains("<<<a red coat>>>");
    }

    @Test
    void theClipOfAChangedSceneOpensOnThePreviewAndNamesNoSeed() {
        FilmTake preview = film.preview(film.first, "a red coat");
        FilmTake shot = film.with(film.shotAgain(film.first),
                new FilmTake.With(null, null, "slowly", null, List.of(preview.id())), false, null);

        SystemRunRequest again = request(clip, shot);

        assertThat(again.sources()).extracting(SystemRunRequest.Source::runId).containsExactly(preview.runId());
        assertThat(JSON.readTree(again.input()).path("prompt").asString()).contains("<<<slowly>>>");
        assertThat(again.steps().getFirst().config() + again.input()).doesNotContainIgnoringCase("seed");
    }
}
