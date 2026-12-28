package com.flowcortex.film.application;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.settings.api.Settings;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Starts the writing of a script within the member's limits: how many are written at once and how many are asked for
 * on one day. A start and a resume of a failed script count; the writer's own further attempts do not.
 */
@Component
class FilmScripts {

    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final FilmStore store;
    private final Settings settings;
    private final Clock clock;

    FilmScripts(FilmStore store, Settings settings, Clock clock) {
        this.store = store;
        this.settings = settings;
        this.clock = clock;
    }

    /**
     * Stores the new film; false when its request key already made one.
     *
     * @throws FilmScriptLimitException above a limit, and no film is made
     */
    boolean start(Film.New film) {
        LocalDate day = today();
        int atOnce = settings.get(FilmScriptSettings.AT_ONCE).effective();
        int perDay = settings.get(FilmScriptSettings.PER_DAY).effective();
        return started(store.insertCounted(film, day, atOnce, perDay), day, atOnce, perDay);
    }

    /**
     * Refuses a member who is at a limit already, before work is done for a start that {@link #start} would refuse.
     *
     * @throws FilmScriptLimitException above a limit
     */
    void requireRoom(UUID ownerId) {
        LocalDate day = today();
        int atOnce = settings.get(FilmScriptSettings.AT_ONCE).effective();
        int perDay = settings.get(FilmScriptSettings.PER_DAY).effective();
        started(store.scriptRoom(ownerId, day, atOnce, perDay), day, atOnce, perDay);
    }

    /**
     * Sends a failed script back to the writer; false when it is not failed (any more).
     *
     * @throws FilmScriptLimitException above a limit, and the script stays failed
     */
    boolean rewrite(UUID ownerId, UUID filmId) {
        LocalDate day = today();
        int atOnce = settings.get(FilmScriptSettings.AT_ONCE).effective();
        int perDay = settings.get(FilmScriptSettings.PER_DAY).effective();
        Instant now = clock.instant();
        return started(store.rewriteCounted(ownerId, filmId, day, atOnce, perDay, now), day, atOnce, perDay);
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZONE);
    }

    private static boolean started(FilmStore.ScriptStart result, LocalDate day, int atOnce, int perDay) {
        return switch (result) {
            case STARTED -> true;
            case SKIPPED -> false;
            case AT_ONCE -> throw FilmScriptLimitException.atOnce(atOnce);
            case PER_DAY -> throw FilmScriptLimitException.perDay(perDay,
                    day.plusDays(1).atStartOfDay(ZONE).toInstant());
        };
    }
}
