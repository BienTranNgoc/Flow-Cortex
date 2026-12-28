package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class FilmMusicTest {

    /** An entry of the list with all that the notebook writes. */
    static String entry(String id, String mood) {
        return """
                {"id":"%1$s","mood":"%2$s","seconds":175.0,"file":"%1$s.mp3","sha256":"abc","bytes":4200000,
                 "model_id":"model","model_revision":"rev","code_commit":"commit","licence":"MIT",
                 "date":"2026-12-28","seed":101,"description":"quiet tune","key":"content/film-music/%1$s.mp3"}"""
                .formatted(id, mood);
    }

    static FilmMusic set(String... entries) {
        return new FilmMusic(Arrays.stream(entries).collect(Collectors.joining(",", "[", "]")));
    }

    @Test
    void aFilmIsGivenATrackOfItsMoodByItsIdAndAnEmptySetGivesNone() {
        FilmMusic music = set(entry("calm-b", "calm"), entry("calm-a", "calm"), entry("sad-a", "sad"));
        List<UUID> films = IntStream.range(0, 40).mapToObj(i -> UUID.randomUUID()).toList();

        for (UUID film : films) {
            assertThat(music.choose("calm", film)).startsWith("calm-")
                    .isEqualTo(set(entry("calm-a", "calm"), entry("calm-b", "calm")).choose("calm", film));
        }
        assertThat(films.stream().map(film -> music.choose("calm", film)).distinct()).hasSize(2);
        assertThat(music.choose("warm", films.getFirst())).isNull();
        assertThat(set().choose("calm", films.getFirst())).isNull();
        assertThat(music.find("gone")).isEmpty();
        assertThat(music.find(null)).isEmpty();
    }

    @Test
    void theShippedListIsReadAndAnEntryWithoutItsOriginIsRefused() {
        assertThatCode(FilmMusic::new).doesNotThrowAnyException();
        for (String field : List.of("model_id", "model_revision", "code_commit", "licence", "date", "description")) {
            String without = entry("calm-a", "calm").replaceFirst("\"" + field + "\":\"[^\"]*\"",
                    "\"" + field + "\":\"\"");
            assertThatThrownBy(() -> set(without)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(field);
        }
        assertThatThrownBy(() -> set(entry("calm-a", "angry"))).hasMessageContaining("mood");
        assertThatThrownBy(() -> set(entry("calm-a", "calm").replace("content/film-music/", "runs/")))
                .hasMessageContaining("key");
        assertThatThrownBy(() -> set(entry("calm-a", "calm").replace("film-music/", "film-music//")))
                .hasMessageContaining("key");
        assertThatThrownBy(() -> set(entry("calm-a", "calm"), entry("calm-a", "calm")))
                .hasMessageContaining("id");
    }
}
