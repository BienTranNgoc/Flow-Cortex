package com.flowcortex.film.application;

import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.film.infrastructure.SceneCheckStore;
import com.flowcortex.workflow.api.WorkflowRunCompleted;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/** Moves a film and its checks on as soon as one of their runs completes, without waiting for a sweep. */
@Component
class FilmRunListener {

    private final FilmStore store;
    private final FilmRunner runner;
    private final SceneCheckStore checkStore;
    private final SceneChecks checks;

    FilmRunListener(FilmStore store, FilmRunner runner, SceneCheckStore checkStore, SceneChecks checks) {
        this.store = store;
        this.runner = runner;
        this.checkStore = checkStore;
        this.checks = checks;
    }

    // The listener has a transaction of its own; starting a run does not belong in it, so it only hands over.
    @ApplicationModuleListener
    void on(WorkflowRunCompleted event) {
        store.findAwaiting(event.ownerId(), event.runId()).forEach(runner::advance);
        checkStore.findAwaiting(event.ownerId(), event.runId()).forEach(checks::advance);
    }
}
