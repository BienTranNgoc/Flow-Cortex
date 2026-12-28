package com.flowcortex.film.application;

import com.flowcortex.film.infrastructure.SceneCheckStore;
import com.flowcortex.jobs.api.ClusterJob;
import java.time.Clock;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * Goes on with every check of a clip that was asked for, and ends those nobody ended in time. A failed run publishes no
 * event and a stopped server loses the work in hand. It starts no check a member did not ask for.
 */
@Component
class SceneCheckSweep implements ClusterJob {

    // shortcut: one batch a pass; page through when more films than this are checked at once.
    private static final int BATCH = 200;

    private final SceneCheckStore store;
    private final SceneChecks checks;
    private final Clock clock;

    SceneCheckSweep(SceneCheckStore store, SceneChecks checks, Clock clock) {
        this.store = store;
        this.checks = checks;
        this.clock = clock;
    }

    @Override
    public String name() {
        return "film.check";
    }

    @Override
    public Duration interval() {
        return Duration.ofSeconds(15);
    }

    @Override
    public void run() {
        store.giveUp(clock.instant());
        store.findOpen(BATCH).forEach(checks::advance);
    }
}
