package com.flowcortex.film.application;

import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.workflow.api.WorkflowRunCompleted;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/** Moves a film on as soon as one of its runs completes, without waiting for the sweep. */
@Component
class FilmRunListener {

    private final FilmStore store;
    private final FilmRunner runner;

    FilmRunListener(FilmStore store, FilmRunner runner) {
        this.store = store;
        this.runner = runner;
    }

    // The listener has a transaction of its own; starting a run does not belong in it, so it only hands over.
    @ApplicationModuleListener
    void on(WorkflowRunCompleted event) {
        store.findAwaiting(event.ownerId(), event.runId()).forEach(runner::advance);
    }
}
