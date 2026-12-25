package com.flowcortex.film.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.infrastructure.FilmStore;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FilmSweepTest {

    private final FilmStore store = mock(FilmStore.class);
    private final FilmRunner runner = mock(FilmRunner.class);

    @Test
    void aFilmThatCannotBeReadDoesNotHoldUpTheOthers() {
        UUID unreadable = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        Film film = mock(Film.class);
        when(film.scriptState()).thenReturn(Film.ScriptState.WRITTEN);
        when(store.findMoving(anyInt(), any())).thenReturn(List.of(unreadable, other));
        when(store.find(unreadable)).thenThrow(new IllegalStateException("stored settings cannot be read"));
        when(store.find(other)).thenReturn(Optional.of(film));

        new FilmSweep(store, runner, Clock.systemUTC()).run();

        verify(runner).advance(other);
    }
}
