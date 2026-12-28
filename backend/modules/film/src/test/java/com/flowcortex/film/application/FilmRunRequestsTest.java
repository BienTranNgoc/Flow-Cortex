package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;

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
