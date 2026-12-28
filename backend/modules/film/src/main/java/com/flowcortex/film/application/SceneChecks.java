package com.flowcortex.film.application;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.SceneCheck;
import com.flowcortex.film.infrastructure.SceneCheckStore;
import com.flowcortex.settings.api.Settings;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Has the clips of a finished film looked at when its owner asks for it, and never without. It is free for the owner
 * and changes nothing of the film: what to do about a finding is a press of its own. The work runs on threads of its
 * own; what a stopping server leaves is found again by the sweep.
 */
@Service
public class SceneChecks {

    private static final Logger LOG = LoggerFactory.getLogger(SceneChecks.class);

    private final FilmService films;
    private final SceneCheckStore store;
    private final SceneCheckWork work;
    private final SceneJudge judge;
    private final Settings settings;
    private final Clock clock;
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    SceneChecks(FilmService films, SceneCheckStore store, SceneCheckWork work, SceneJudge judge, Settings settings,
            Clock clock) {
        this.films = films;
        this.store = store;
        this.work = work;
        this.judge = judge;
        this.settings = settings;
        this.clock = clock;
    }

    /**
     * Asks for a check of every clip in use without a result. A press with nothing left to check changes nothing.
     *
     * @throws ConflictException        for a film that is not finished
     * @throws LocalizedStatusException 503 while film studio is switched off or the model cannot be reached
     * @throws FilmCheckLimitException  when the clips are more than the day's limit leaves; none is checked then
     */
    public void press(UUID ownerId, UUID filmId) {
        Film.Content content = films.get(ownerId, filmId);
        if (!FilmSituation.finished(content)) {
            throw FilmActions.notOffered();
        }
        if (!judge.available()) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    new LocalizedMessage("film.check.unavailable"));
        }
        Instant now = clock.instant();
        List<UUID> clips = SceneCheck.toCheck(content, now).stream().map(FilmTake::id).toList();
        if (clips.isEmpty()) {
            return;
        }
        LocalDate day = FilmCheckSettings.day(now);
        int perDay = settings.get(FilmCheckSettings.PER_DAY).effective();
        SceneCheckStore.Asked asked = store.ask(content.film(), clips, day, perDay, now);
        if (asked == SceneCheckStore.Asked.DAY_FULL) {
            throw new FilmCheckLimitException(perDay, FilmCheckSettings.reopensAt(day));
        }
        // Else another press asked for them, or the film was deleted meanwhile.
        if (asked == SceneCheckStore.Asked.ASKED) {
            advance(filmId);
        }
    }

    /** Goes on with the film's open checks, behind the caller. */
    void advance(UUID filmId) {
        submit(filmId, () -> work.advance(filmId).forEach(ready -> submit(filmId, () -> {
            if (work.judge(ready)) {
                advance(filmId);
            }
        })));
    }

    private void submit(UUID filmId, Runnable step) {
        threads.execute(() -> {
            try {
                step.run();
            } catch (RuntimeException e) {
                // Without its message, which may hold words of the member.
                LOG.warn("Checks of film {} stopped; the sweep goes on: error={}", filmId, e.getClass().getName());
            }
        });
    }

    @PreDestroy
    void stop() {
        threads.shutdownNow();
    }
}
