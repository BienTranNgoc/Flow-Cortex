package com.flowcortex.film.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class FilmDeletionTest {

    private final Films film = new Films();

    @Test
    void aFilmInTheTrashStartsNothingAlsoWhenItWouldCostNothing() {
        film.deletedAt = Films.NOW;

        FilmSituation now = FilmSituation.of(film.content(), 0L, 0L);

        assertThat(now.next()).isEmpty();
        assertThat(now.move()).isEqualTo(FilmSituation.Move.REST);
    }

    @Test
    void aWholeStoryboardBackFromTheTrashCanStillBeChangedAndStartsNothing() {
        film.storyboard();
        film.ceiling = null;

        FilmSituation now = FilmSituation.of(film.content(), 0L, 100L);

        assertThat(FilmSituation.boardOpen(film.content(), 0L)).isTrue();
        assertThat(now.move()).isEqualTo(FilmSituation.Move.REST);
        assertThat(now.offer(FilmSituation.Action.SHOOT)).isPresent();
    }

    @Test
    void aFilmWithoutAScriptHasNoOpenStoryboard() {
        film.ceiling = null;
        Film.Content empty = new Film.Content(film.content().film(), List.of(), List.of(), List.of(), List.of(),
                List.of());

        assertThat(FilmSituation.boardOpen(empty, null)).isFalse();
    }

    @Test
    void aStoryboardWithItemsLeftAndNoAgreedTotalStaysClosed() {
        film.done(FilmTake.Kind.CHARACTER, film.girl.id());
        film.ceiling = null;

        assertThat(FilmSituation.boardOpen(film.content(), 50L)).isFalse();
    }
}
