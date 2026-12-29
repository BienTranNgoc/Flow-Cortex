package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.trash.api.TrashBin;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;

class FilmLibraryTest {

    @Test
    void aFinishedFilmWithACardIsListedWithEverySceneShot() {
        Films film = new Films();
        film.done(FilmTake.Kind.PICTURE, film.card(3, "Nửa đêm.").id());
        film.finished();
        FilmStore store = mock(FilmStore.class);
        when(store.readNewest(film.owner, 24)).thenReturn(List.of(film.content()));
        FilmLibrary library = new FilmLibrary(mock(FilmService.class), store, mock(FilmViews.class),
                mock(FilmPrices.class), mock(TrashBin.class), Clock.systemUTC());

        assertThat(library.newest(film.owner, 24)).singleElement().satisfies(card -> {
            assertThat(card.clipsDone()).isEqualTo(2);
            assertThat(card.clipsTotal()).isEqualTo(2);
        });
    }
}
