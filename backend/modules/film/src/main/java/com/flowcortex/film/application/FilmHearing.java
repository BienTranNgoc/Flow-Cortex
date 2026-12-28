package com.flowcortex.film.application;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.LineHearing;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.film.infrastructure.LineHearingStore;
import com.flowcortex.workflow.api.SystemRunState;
import com.flowcortex.workflow.api.SystemRuns;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Has the sound of each new line heard, for nothing and beside all other work: nothing of a film waits for it and no
 * failure of it leaves this class. It may run twice at once, also on two servers: a sound is taken by one row, and
 * its run's request key names that sound, so a second start gives the first run.
 */
@Component
class FilmHearing {

    private static final Logger LOG = LoggerFactory.getLogger(FilmHearing.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final FilmStore store;
    private final LineHearingStore hearings;
    private final SystemRuns runs;
    private final FilmProperties properties;
    private final Clock clock;

    FilmHearing(FilmStore store, LineHearingStore hearings, SystemRuns runs, FilmProperties properties,
            Clock clock) {
        this.store = store;
        this.hearings = hearings;
        this.runs = runs;
        this.properties = properties;
        this.clock = clock;
    }

    /** Ends what was heard and starts what is to be heard, as many at once as may be. Never throws. */
    void advance(UUID filmId) {
        quietly(filmId, () -> {
            Film.Content content = store.read(filmId).orElse(null);
            if (content == null) {
                return;
            }
            content.hearings().stream().filter(LineHearing::open)
                    .forEach(hearing -> quietly(hearing.takeId(), () -> settle(content, hearing)));
            if (!properties.hearLines()) {
                return;
            }
            for (FilmTake sound : LineHearing.toHear(content, clock.instant())) {
                // Refused: enough are open, the film was deleted, or another server is at it and goes on.
                if (!hearings.take(filmId, sound.id(), LineHearing.AT_ONCE, clock.instant())) {
                    return;
                }
                quietly(sound.id(), () -> start(content, sound.id()));
            }
        });
    }

    /** What fails is tried again by a later pass, until the hearing is too late. */
    private static void quietly(UUID id, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            // Without its message, which may hold what was heard.
            LOG.warn("Hearing of a film's lines failed for now: id={} error={}", id, e.getClass().getName());
        }
    }

    private void settle(Film.Content content, LineHearing hearing) {
        UUID sound = hearing.takeId();
        Instant now = clock.instant();
        if (hearing.late(now)) {
            hearings.failed(sound, LineHearing.TOO_LATE, now);
            return;
        }
        if (hearing.runId() == null) {
            start(content, sound);
            return;
        }
        SystemRunState state = runs.states(content.film().ownerId(), List.of(hearing.runId())).stream()
                .findFirst().orElse(null);
        if (state == null) {
            hearings.failed(sound, "run_missing", now);
            return;
        }
        switch (state.status()) {
            case "completed" -> words(state).ifPresentOrElse(words -> hearings.heard(sound, words, now),
                    () -> hearings.failed(sound, "output_unreadable", now));
            case "error", "cancelled" -> hearings.failed(sound,
                    state.failureCode() == null ? "run_failed" : state.failureCode(), now);
            default -> {
                // Still being heard.
            }
        }
    }

    /**
     * Starts the run of a taken sound, or finds the one a crash left without its id. In the Trash, or once hearing is
     * switched off, only the latter.
     */
    private void start(Film.Content content, UUID soundId) {
        Film film = content.film();
        String key = "film:" + film.id() + ":HEARING:" + soundId + ":1";
        if (film.deletedAt() != null || !properties.hearLines()) {
            runs.started(film.ownerId(), key).ifPresentOrElse(run -> hearings.running(soundId, run),
                    () -> hearings.failed(soundId, film.deletedAt() != null ? "film_deleted" : "switched_off",
                            clock.instant()));
            return;
        }
        FilmTake sound = content.takes().stream().filter(take -> take.id().equals(soundId)).findFirst()
                .orElseThrow();
        // Agreed at nothing: a hearing that has a price is refused and never charged.
        hearings.running(soundId, runs.start(film.ownerId(), FilmRunRequests.hearing(content, sound), 0, key).id());
    }

    /** The heard words, maybe none; empty when the answer is not one of words with their times. */
    private static Optional<List<LineHearing.Word>> words(SystemRunState state) {
        String output = state.steps().isEmpty() ? null : state.steps().getLast().output();
        if (output == null) {
            return Optional.empty();
        }
        JsonNode answer;
        try {
            answer = JSON.readTree(output).path("words");
        } catch (JacksonException text) {
            return Optional.empty();
        }
        if (!answer.isArray()) {
            return Optional.empty();
        }
        List<LineHearing.Word> words = new ArrayList<>();
        for (JsonNode word : answer) {
            if (!word.path("word").isString() || !word.path("startMs").canConvertToInt()
                    || !word.path("endMs").canConvertToInt()) {
                return Optional.empty();
            }
            words.add(new LineHearing.Word(word.path("word").asString(), word.path("startMs").asInt(),
                    word.path("endMs").asInt()));
        }
        return Optional.of(words);
    }
}
