package com.flowcortex.film.application;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.film.infrastructure.SceneCheckStore;
import com.flowcortex.workflow.api.WorkflowRunCompleted;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FilmRunListenerTest {

    private final FilmStore store = mock(FilmStore.class);
    private final FilmRunner runner = mock(FilmRunner.class);
    private final SceneCheckStore checkStore = mock(SceneCheckStore.class);
    private final SceneChecks checks = mock(SceneChecks.class);
    private final UUID owner = UUID.randomUUID();
    private final UUID run = UUID.randomUUID();
    private final UUID film = UUID.randomUUID();

    private void completed() {
        new FilmRunListener(store, runner, checkStore, checks).on(new WorkflowRunCompleted(run, owner));
    }

    @Test
    void theFramesOfACheckMoveTheChecksOfTheirFilmOnAndNotTheFilm() {
        when(checkStore.findAwaiting(owner, run)).thenReturn(List.of(film));

        completed();

        verify(checks).advance(film);
        verifyNoInteractions(runner);
    }

    @Test
    void aRunOfAFilmMovesTheFilmOnAndNoCheck() {
        when(store.findAwaiting(owner, run)).thenReturn(List.of(film));

        completed();

        verify(runner).advance(film);
        verifyNoInteractions(checks);
    }
}
