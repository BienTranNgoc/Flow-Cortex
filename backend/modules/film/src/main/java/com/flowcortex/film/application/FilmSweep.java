package com.flowcortex.film.application;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.jobs.api.ClusterJob;
import java.time.Clock;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * Moves every film that is under way. A failed run publishes no event and a restart loses the work in hand, so this
 * is what brings a film back.
 */
@Component
class FilmSweep implements ClusterJob {

    // shortcut: one batch a pass; page through when more films than this are under way at once.
    static final int BATCH = 200;

    private final FilmStore store;
    private final FilmRunner runner;

    private final Clock clock;

    FilmSweep(FilmStore store, FilmRunner runner, Clock clock) {
        this.store = store;
        this.runner = runner;
        this.clock = clock;
    }

    @Override
    public String name() {
        return "film.drive";
    }

    @Override
    public Duration interval() {
        return Duration.ofSeconds(15);
    }

    @Override
    public void run() {
        store.findMoving(BATCH, clock.instant()).forEach(filmId -> store.find(filmId).ifPresent(film -> {
            if (film.scriptState() == Film.ScriptState.WRITING) {
                runner.write(filmId);
            } else {
                runner.advance(filmId);
            }
        }));
    }
}
