package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.domain.Voice;
import com.flowcortex.workflow.api.SystemRunRequest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class FilmRunRequestsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Films film = new Films();

    private SystemRunRequest request(FilmTake.Kind kind, UUID item) {
        return FilmRunRequests.of(film.content(), new Item(kind, item), UUID.randomUUID(),
                List.of(new Voice("v1", "a girl", "female"), new Voice("v2", "a man", "male")));
    }

    @Test
    void aLineCarriesTheVoiceAndItsGender() {
        JsonNode input = JSON.readTree(request(FilmTake.Kind.LINE, film.told.id()).input());

        assertThat(input.path("voice").asString()).isEqualTo("v2");
        assertThat(input.path("voiceGender").asString()).isEqualTo("male");
    }

    @Test
    void aLineIsReadWithTheWordsAndVoiceOfItsTry() {
        FilmTake take = film.with(
                film.take(FilmTake.Kind.LINE, film.line.id(), 2, FilmTake.Status.STARTING, null, null),
                new FilmTake.With("Vâng ạ.", "v2", null), false, null);

        JsonNode input = JSON.readTree(FilmRunRequests.of(film.content(),
                new Item(FilmTake.Kind.LINE, film.line.id()), take.id(), List.of()).input());

        assertThat(input.path("script").asString()).isEqualTo("Vâng ạ.");
        assertThat(input.path("voice").asString()).isEqualTo("v2");
    }

    @Test
    void aPictureIsDrawnFromTheTriesItRecordedWithEveryChangeAskedBeforeTheRules() {
        film.storyboard();
        Item sheet = new Item(FilmTake.Kind.CHARACTER, film.girl.id());
        FilmTake first = FilmSituation.newest(film.content(), sheet).orElseThrow();
        FilmTake place = FilmSituation.newest(film.content(),
                new Item(FilmTake.Kind.PLACE, film.yard.id())).orElseThrow();
        FilmTake redrawn = film.with(film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 2,
                FilmTake.Status.SUCCEEDED, 10L, null), new FilmTake.With(null, null, "a red dress"), false, null);

        SystemRunRequest old = picture(new FilmTake.With(null, null, null, null, List.of(first.id(), place.id())));
        assertThat(old.sources()).extracting(SystemRunRequest.Source::runId)
                .containsExactly(first.runId(), place.runId());
        assertThat(prompt(old)).doesNotContain("<<<");

        SystemRunRequest now = picture(
                new FilmTake.With(null, null, "a moon", "at dusk", List.of(redrawn.id(), place.id())));
        assertThat(now.sources()).extracting(SystemRunRequest.Source::runId)
                .containsExactly(redrawn.runId(), place.runId());
        assertThat(prompt(now)).containsSubsequence("<<<a moon>>>", "<<<at dusk>>>", "Na now: <<<a red dress>>>",
                "these characters only", "No text");
    }

    private SystemRunRequest picture(FilmTake.With with) {
        FilmTake take = film.with(
                film.take(FilmTake.Kind.PICTURE, film.first.id(), 2, FilmTake.Status.STARTING, null, null),
                with, false, null);
        return FilmRunRequests.of(film.content(), new Item(FilmTake.Kind.PICTURE, film.first.id()), take.id(),
                List.of());
    }

    private static String prompt(SystemRunRequest request) {
        return JSON.readTree(request.steps().getFirst().config()).path("prompt").asString();
    }

    @Test
    void theVoiceTrackIsARunOfItsOwnThatTheJoinReadsAsNarration() {
        film.storyboard();
        film.done(FilmTake.Kind.CLIP, film.first.id());
        film.done(FilmTake.Kind.CLIP, film.second.id());

        SystemRunRequest track = request(FilmTake.Kind.TRACK, film.id);
        assertThat(track.steps()).extracting(SystemRunRequest.Step::type).containsExactly("timeline_audio");
        assertThat(track.keepResult()).isFalse();

        film.done(FilmTake.Kind.TRACK, film.id);
        SystemRunRequest join = request(FilmTake.Kind.CUT, film.id);
        assertThat(join.steps()).extracting(SystemRunRequest.Step::type).containsExactly("concat_video");
        assertThat(join.keepResult()).isTrue();
        assertThat(join.sources()).extracting(SystemRunRequest.Source::name)
                .containsExactly("clip_1", "clip_2", "narration");
        assertThat(join.sources().getLast().outputName()).isEqualTo("timeline.mp3");
    }
}
