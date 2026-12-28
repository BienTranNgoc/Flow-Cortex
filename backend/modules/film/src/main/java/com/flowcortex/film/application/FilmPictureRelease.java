package com.flowcortex.film.application;

import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.jobs.api.PublicationRetryPolicy;
import com.flowcortex.media.api.MediaJobs;
import java.time.Duration;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Hands the pictures and the own music of a purged film back to expiry after the purge has committed. A failure of the
 * object store escapes, so that the publication is tried again: for a week, since giving up would keep members' files
 * for ever.
 */
@Component
class FilmPictureRelease implements PublicationRetryPolicy {

    private static final int MAX_ATTEMPTS = 174;
    private static final int LONGEST_WAIT_MINUTES = 60;

    private final FilmStore store;
    private final MediaJobs media;

    FilmPictureRelease(FilmStore store, MediaJobs media) {
        this.store = store;
        this.media = media;
    }

    @ApplicationModuleListener
    void on(FilmPicturesUnused event) {
        if (store.find(event.filmId()).isEmpty()) {
            event.pictureIds().forEach(media::releaseFilmPicture);
        }
    }

    @Override
    public Class<?> eventType() {
        return FilmPicturesUnused.class;
    }

    @Override
    public int maxAttempts() {
        return MAX_ATTEMPTS;
    }

    @Override
    public Duration delayAfter(int attempts) {
        int doublings = Math.min(Math.max(attempts, 1) - 1, 6);
        return Duration.ofMinutes(Math.min(1L << doublings, LONGEST_WAIT_MINUTES));
    }

    @Override
    public boolean critical() {
        return true;
    }

    @Override
    public String describe(Object event) {
        return "filmId=" + ((FilmPicturesUnused) event).filmId();
    }
}
