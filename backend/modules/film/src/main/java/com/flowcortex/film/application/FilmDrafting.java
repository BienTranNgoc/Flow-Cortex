package com.flowcortex.film.application;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmStyle;
import com.flowcortex.film.domain.Layout;
import com.flowcortex.film.domain.Voices;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.media.api.MediaJobs;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Writes the script of a started film and lays it out, once. The call waits on the models, so it belongs on a
 * background thread. It does not ask the switch: a film already started is taken to its storyboard.
 */
@Service
public class FilmDrafting {

    private static final Logger LOG = LoggerFactory.getLogger(FilmDrafting.class);
    /** On top of the models' worst case before another server may take over a silent claim. */
    private static final Duration MARGIN = Duration.ofMinutes(1);

    public enum Result {
        /** The script is stored with its items. */
        WRITTEN,
        /** The film is marked failed. */
        FAILED,
        /** Not this caller's turn: another has the film, or nothing is left to write. */
        SKIPPED
    }

    /** An error that repeats would otherwise call paid models for ever. */
    static final int MAX_ATTEMPTS = 3;

    private final FilmStore store;
    private final ScriptWriter writer;
    private final FilmProperties properties;
    private final FilmMusic music;
    private final MediaJobs media;
    private final FilmReferences references;
    private final Clock clock;
    /** The claims this server is writing under, to give them back when it stops. */
    private final Map<UUID, UUID> held = new ConcurrentHashMap<>();

    FilmDrafting(FilmStore store, ScriptWriter writer, FilmProperties properties, FilmMusic music, MediaJobs media,
            FilmReferences references, Clock clock) {
        this.references = references;
        this.store = store;
        this.writer = writer;
        this.properties = properties;
        this.music = music;
        this.media = media;
        this.clock = clock;
    }

    public Result write(UUID filmId) {
        Film film = store.find(filmId).orElse(null);
        if (film == null) {
            return Result.SKIPPED;
        }
        // Before the claim: a store that does not answer costs no attempt, and the sweep asks again.
        boolean picturesKept = references.keep(film);
        UUID claim = UUID.randomUUID();
        Instant now = clock.instant();
        OptionalInt attempt = store.claimWriting(filmId, claim, now, now.minus(writer.worstCase().plus(MARGIN)));
        if (attempt.isEmpty()) {
            return Result.SKIPPED;
        }
        if (!picturesKept) {
            return fail(filmId, claim, FilmFailure.PICTURES_GONE, "a picture is not in the store");
        }
        // Past the last attempt when the servers of the earlier ones died without saying so.
        if (attempt.getAsInt() > MAX_ATTEMPTS) {
            return fail(filmId, claim, FilmFailure.WRITER_BUSY, "no attempt finished");
        }
        held.put(filmId, claim);
        boolean ended = false;
        try {
            Result result = write(film, filmId, claim);
            ended = true;
            return result;
        } finally {
            held.remove(filmId, claim);
            if (!ended) {
                giveUp(filmId, claim, attempt.getAsInt());
            }
        }
    }

    /** Gives the claims back without counting the attempts: a server that stops breaks nothing in them. */
    void releaseAll() {
        held.forEach((filmId, claim) -> store.releaseWriting(filmId, claim, true, clock.instant()));
        held.clear();
    }

    /** After an unexpected error: the next sweep tries again at once, or the film fails at its last attempt. */
    private void giveUp(UUID filmId, UUID claim, int attempt) {
        try {
            if (attempt < MAX_ATTEMPTS) {
                store.releaseWriting(filmId, claim, false, clock.instant());
            } else {
                fail(filmId, claim, FilmFailure.WRITER_BUSY, "it broke at each attempt");
            }
        } catch (RuntimeException e) {
            // Must not hide the error that broke the writing; the claim goes stale instead.
            LOG.warn("Claim of film {} not given back", filmId, e);
        }
    }

    private Result write(Film film, UUID filmId, UUID claim) {
        if (properties.voices().isEmpty()) {
            return fail(filmId, claim, FilmFailure.WRITER_UNAVAILABLE, "no voice is configured");
        }
        FilmStyle style = FilmStyle.of(film.style()).orElseThrow();
        FilmReferences.Given given = references.read(filmId);
        return switch (writer.write(film.input(), style, properties.voices(), given)) {
            case ScriptWriter.Outcome.Written written -> {
                Layout layout = Layout.of(written.script(), Voices.assign(written.script(), properties.voices()),
                        given.references());
                // A film of the first recipe has no mix to hold music, and the member's own music wins, even one gone.
                String track = film.captioned() && film.ownMusic() == null
                        ? track(written.script().mood(), filmId) : null;
                yield store.saveStoryboard(filmId, claim, layout, track, clock.instant())
                        ? Result.WRITTEN : Result.SKIPPED;
            }
            case ScriptWriter.Outcome.Broken broken ->
                    fail(filmId, claim, FilmFailure.SCRIPT_REJECTED, String.join(" ", broken.rules()));
            case ScriptWriter.Outcome.Failed failed -> fail(filmId, claim, failed.failure(), "the model gave none");
        };
    }

    /** The film's track, {@code null} when its file is missing, so that the page promises no music it cannot give. */
    private String track(String mood, UUID filmId) {
        String id = music.choose(mood, filmId);
        try {
            return music.find(id).filter(track -> media.hasStockSound(track.key())).map(FilmMusic.Track::id)
                    .orElse(null);
        } catch (RuntimeException unknown) {
            // The script is written and paid for; the file is looked for again before the mix.
            LOG.warn("Music file not looked for: film={} track={}", filmId, id, unknown);
            return id;
        }
    }

    private Result fail(UUID filmId, UUID claim, FilmFailure failure, String reason) {
        if (!store.failScript(filmId, claim, failure.code(), clock.instant())) {
            return Result.SKIPPED;
        }
        LOG.warn("Script of film {} failed: {}: {}", filmId, failure.code(), reason);
        return Result.FAILED;
    }
}
