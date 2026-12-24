package com.flowcortex.film.application;

import jakarta.annotation.PreDestroy;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Runs a film's work on threads of its own, so that neither a request nor the shared job runner waits for it.
 * Nothing is lost when the server stops: the sweep finds the film again.
 */
@Component
public class FilmRunner {

    private static final Logger LOG = LoggerFactory.getLogger(FilmRunner.class);

    private final FilmDrafting drafting;
    private final FilmDriver driver;
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final Set<UUID> writing = ConcurrentHashMap.newKeySet();

    FilmRunner(FilmDrafting drafting, FilmDriver driver) {
        this.drafting = drafting;
        this.driver = driver;
    }

    /** Writes the script, unless this server is already at it, and goes on to the first item. */
    void write(UUID filmId) {
        if (!writing.add(filmId)) {
            return;
        }
        submit(filmId, () -> {
            try {
                if (drafting.write(filmId) == FilmDrafting.Result.WRITTEN) {
                    driver.advance(filmId);
                }
            } finally {
                writing.remove(filmId);
            }
        });
    }

    void advance(UUID filmId) {
        submit(filmId, () -> driver.advance(filmId));
    }

    private void submit(UUID filmId, Runnable work) {
        threads.execute(() -> {
            try {
                work.run();
            } catch (RuntimeException e) {
                LOG.warn("Work on film {} failed; the sweep tries again", filmId, e);
            }
        });
    }

    @PreDestroy
    void stop() {
        // Before the interrupt: a claim given back first cannot be failed by the work the interrupt breaks.
        drafting.releaseAll();
        threads.shutdownNow();
    }
}
