package com.flowcortex.film.application;

import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmFrame;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaObjectMissingException;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.RunResultView;
import com.flowcortex.workflow.api.SystemRunRequest;
import com.flowcortex.workflow.api.SystemRunState;
import com.flowcortex.workflow.api.SystemRuns;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Takes a written film further: ends the tries whose runs ended and starts everything that may start now. It holds no
 * lock over a run's start and may run twice at once, also on two servers: a try is taken by a conditional write, and its run's request
 * key is (film, item, try number), so a second start gives the first run. It does not ask the switch: work already
 * started is finished.
 */
@Component
public class FilmDriver {

    private static final Logger LOG = LoggerFactory.getLogger(FilmDriver.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** A try whose run cannot be started for this long is given up. */
    static final Duration START_GIVEN_UP = Duration.ofMinutes(15);
    private static final int MAX_PICTURE_BYTES = 32 * 1024 * 1024;
    private static final String MUSIC = "music";

    private final FilmStore store;
    private final SystemRuns runs;
    private final FilmPrices prices;
    private final FilmProperties properties;
    private final MediaJobs media;
    private final FilmMusic music;
    private final FilmHearing hearing;
    private final Clock clock;

    FilmDriver(FilmStore store, SystemRuns runs, FilmPrices prices, FilmProperties properties, MediaJobs media,
            FilmMusic music, FilmHearing hearing, Clock clock) {
        this.store = store;
        this.runs = runs;
        this.prices = prices;
        this.properties = properties;
        this.media = media;
        this.music = music;
        this.hearing = hearing;
        this.clock = clock;
    }

    void advance(UUID filmId) {
        try {
            move(filmId);
        } finally {
            // Last, so that nothing of the film waits for it.
            hearing.advance(filmId);
        }
    }

    private void move(UUID filmId) {
        Film.Content content = store.read(filmId).orElse(null);
        if (content == null || content.film().scriptState() != Film.ScriptState.WRITTEN) {
            return;
        }
        Film film = content.film();
        // Also a try given up by one server while another was starting its run: that run is paid for, so it is read.
        List<FilmTake> unsettled = content.takes().stream().filter(FilmSituation::unsettled).toList();
        if (!unsettled.isEmpty()) {
            for (FilmTake take : unsettled) {
                // One try that cannot be read, such as a picture the store does not give now, holds no other.
                try {
                    if (take.runId() != null) {
                        settle(film, take);
                    } else {
                        // Read again: the tries settled before this one count as spent, and a deletion is seen.
                        Film.Content now = store.read(filmId).orElseThrow();
                        start(now, take, prices.remaining(now, take.kind().ofShoot(), true));
                    }
                } catch (RuntimeException e) {
                    LOG.warn("Try of a film not read; a later pass tries again: take={} kind={}", take.id(),
                            take.kind(), e);
                }
            }
            content = store.read(filmId).orElseThrow();
        }
        startNext(content);
    }

    /**
     * Starts one item after another, reading and pricing again before each, so that the agreed price stays a real
     * limit. It ends when nothing may start, no place is free or a start gave no run; a film whose last start gave no
     * run starts nothing new.
     */
    private void startNext(Film.Content content) {
        Film film = content.film();
        UUID filmId = film.id();
        boolean startLost = content.takes().stream()
                .anyMatch(take -> take.status() == FilmTake.Status.STARTING && take.runId() == null);
        Set<Item> passed = new HashSet<>();
        boolean full = false;
        // Every round takes an item or passes one, so no more rounds than items are needed.
        int rounds = FilmSituation.storyboardItems(content).size() + FilmSituation.shootItems(content).size();
        for (int round = 0; round < rounds; round++) {
            // Changes of the storyboard of a shot film come first, against the storyboard's total. A finished film
            // works on both stages, each against its own.
            boolean finished = FilmSituation.finished(content);
            boolean shoot = finished || film.shootStartedAt() != null && !FilmSituation.boardAtWork(content);
            boolean board = finished || !shoot;
            Long boardPrice = board ? prices.remaining(content, false, true) : null;
            Long shootPrice = shoot ? prices.remaining(content, true, true) : null;
            boolean priced = (!board || boardPrice != null) && (!shoot || shootPrice != null);
            FilmSituation now = FilmSituation.of(content, boardPrice, shootPrice);
            if (now.move() == FilmSituation.Move.REST) {
                // A price the engine could not give for now is no reason to leave the film, and neither is a run
                // still to be read. A film in the Trash needs no price to be left.
                if ((priced || film.deletedAt() != null)
                        && content.takes().stream().noneMatch(FilmSituation::unsettled)) {
                    store.rest(filmId, film.updatedAt());
                }
                return;
            }
            boolean noPlace = full;
            Item item = startLost ? null : now.next().stream()
                    .filter(it -> !passed.contains(it) && !(noPlace && placesFor(it.kind()) != null))
                    .findFirst().orElse(null);
            if (item == null) {
                return;
            }
            int number = FilmSituation.newest(content, item).map(take -> take.tryNumber() + 1).orElse(1);
            Integer atOnce = placesFor(item.kind());
            FilmTake.With with = FilmSituation.toMake(content, item);
            // An item above the limit of all films is not taken: the film stays moving and a later pass asks again.
            Optional<UUID> taking = atOnce != null
                    ? store.takeTurn(filmId, item.kind(), item.id(), number, with, atOnce, clock.instant())
                    : store.startTake(filmId, item.kind(), item.id(), number, with, clock.instant());
            if (taking.isEmpty()) {
                passed.add(item);
                full |= atOnce != null;
                continue;
            }
            // The film row too: a press since the last reading may have agreed to another total.
            Film.Content taken = store.read(filmId).orElseThrow();
            // What is left as of this reading: an item that ended since the last one counts as spent here, and the
            // older price would count it a second time and stop the film for a risen price.
            if (!start(taken, FilmSituation.newest(taken, item).orElseThrow(),
                    prices.remaining(taken, item.kind().ofShoot(), false))) {
                return;
            }
            content = store.read(filmId).orElseThrow();
            film = content.film();
        }
    }

    /** The limit of all films for this kind of work, or {@code null} when it has none. */
    private Integer placesFor(FilmTake.Kind kind) {
        return switch (kind) {
            case CHARACTER, PLACE, PICTURE -> properties.picturesAtOnce();
            case CLIP -> properties.clipsAtOnce();
            case JOIN, MIX, CUT -> properties.finishingAtOnce();
            case LINE, TRACK -> null;
        };
    }

    /**
     * Starts the run of a taken try, or finds the one a crash left without its id. {@code remaining} is what the
     * try's stage still costs. False when the try got no run.
     */
    private boolean start(Film.Content content, FilmTake take, Long remaining) {
        Film film = content.film();
        Item item = new Item(take.kind(), take.itemId());
        boolean shoot = take.kind().ofShoot();
        try {
            if (film.deletedAt() != null) {
                // A film in the Trash starts no run: a run a crash left without its id is found, else the try fails
                // free of charge.
                Optional<UUID> started = runs.started(film.ownerId(), requestKey(film.id(), take));
                if (started.isPresent()) {
                    store.takeRunning(take.id(), started.get(), clock.instant());
                    return true;
                }
                fail(take, "film_deleted");
                return false;
            }
            SystemRunRequest.Source sound = null;
            if (item.kind() == FilmTake.Kind.MIX && (film.trackToPlay() != null || film.ownMusicToPlay() != null)) {
                // Before the store is asked: a run a crash left without its id is paid and has its music already.
                Optional<UUID> started = runs.started(film.ownerId(), requestKey(film.id(), take));
                if (started.isPresent()) {
                    store.takeRunning(take.id(), started.get(), clock.instant());
                    return true;
                }
                sound = film.ownMusicToPlay() != null ? ownMusic(film) : track(film);
            }
            SystemRunRequest request = FilmRunRequests.of(content, item, take.id(), properties.voices(), sound);
            // A price that is no longer covered still finds a run already started, and starts no new one.
            long agreed = -1;
            if (FilmSituation.covered(content, shoot, remaining)) {
                agreed = runs.quote(film.ownerId(), request).totalCredits();
            }
            try {
                UUID runId = runs.start(film.ownerId(), request, agreed, requestKey(film.id(), take)).id();
                store.takeRunning(take.id(), runId, clock.instant());
                return true;
            } catch (ConflictException changed) {
                if (agreed < 0 && remaining != null) {
                    // Without an agreed total a deletion took it back, and no price rose.
                    boolean takenBack = shoot ? Long.valueOf(0).equals(film.shootAgreedCredits())
                            : film.ceilingCredits() == null;
                    fail(take, takenBack ? "film_deleted" : "price_changed");
                } else {
                    retryOrGiveUp(take, changed);
                }
            }
        } catch (InsufficientCreditsException poor) {
            fail(take, "insufficient_credits");
        } catch (NotFoundException gone) {
            fail(take, "source_missing");
        } catch (RuntimeException e) {
            retryOrGiveUp(take, e);
        }
        return false;
    }

    /**
     * The film's track, looked for before its mix starts. One that is no longer in the list or whose file is gone is
     * dropped for good, so that it never holds the film; a store that cannot be asked throws and is asked again.
     */
    private SystemRunRequest.Source track(Film film) {
        String id = film.trackToPlay();
        FilmMusic.Track track = music.find(id).filter(it -> media.hasStockSound(it.key())).orElse(null);
        if (track == null) {
            LOG.warn("Music of a film cannot be had; it is made without: film={} track={}", film.id(), id);
            store.dropMusic(film.id(), id);
            return null;
        }
        return SystemRunRequest.Source.stock(MUSIC, track.key());
    }

    /** As {@link #track} for the member's own music: one that is gone or refused is given up for good. */
    private SystemRunRequest.Source ownMusic(Film film) {
        UUID music = film.ownMusicToPlay();
        if (!media.hasFilmMusic(film.ownerId(), music)) {
            LOG.warn("Own music of a film cannot be had; it is made without: film={}", film.id());
            store.loseOwnMusic(film.id());
            return null;
        }
        return SystemRunRequest.Source.filmPicture(MUSIC, music);
    }

    private void retryOrGiveUp(FilmTake take, RuntimeException why) {
        LOG.warn("Item of a film not started: take={} kind={}", take.id(), take.kind(), why);
        if (take.createdAt().plus(START_GIVEN_UP).isBefore(clock.instant())) {
            fail(take, "start_lost");
        }
    }

    /** A try that never got a run; one another server has given a run meanwhile is left to be read from it. */
    private void fail(FilmTake take, String code) {
        store.failStart(take.id(), code, clock.instant());
    }

    private void settle(Film film, FilmTake take) {
        SystemRunState state = runs.states(film.ownerId(), List.of(take.runId())).stream().findFirst().orElse(null);
        if (state == null) {
            store.settleTake(take.id(), FilmTake.Settled.failed("run_missing", null, 0L), clock.instant());
            return;
        }
        FilmTake.Settled end = switch (state.status()) {
            case "completed" -> succeeded(film, take.kind(), state);
            case "error", "cancelled" -> FilmTake.Settled.failed(failureCode(state), state.failureMessage(),
                    state.creditsCharged());
            default -> null;
        };
        if (end != null) {
            store.settleTake(take.id(), end, clock.instant());
        }
    }

    private static String failureCode(SystemRunState state) {
        String code = state.failureCode();
        if (code == null) {
            return "cancelled".equals(state.status()) ? "run_cancelled" : "run_failed";
        }
        // Credits spent elsewhere between a run's start and its charge: the same stop as a refused start.
        return "INSUFFICIENT_CREDITS".equals(code) ? "insufficient_credits" : code;
    }

    /**
     * A completed run whose result cannot be used is a fault of the system: its charge goes back before the try is
     * settled, so a stop in between only repeats a refund that changes nothing.
     */
    private FilmTake.Settled unusable(UUID ownerId, SystemRunState state, String code) {
        runs.refund(ownerId, state.runId());
        return FilmTake.Settled.failed(code, null, 0L);
    }

    private FilmTake.Settled succeeded(Film film, FilmTake.Kind kind, SystemRunState state) {
        UUID ownerId = film.ownerId();
        // The item is what the run's last step made.
        SystemRunState.Step last = state.steps().getLast();
        RunResultView.Output output = last.outputs().stream()
                .filter(it -> switch (kind) {
                    case CHARACTER, PLACE, PICTURE -> it.name().startsWith("image-");
                    case LINE -> it.name().equals("speech.wav");
                    case CLIP -> it.name().equals("clip.mp4");
                    case TRACK -> it.name().equals("timeline.mp3");
                    case JOIN, MIX, CUT -> it.name().equals("video.mp4");
                })
                .findFirst().orElse(null);
        Integer duration = duration(last.output());
        // Without its length a line cannot be placed.
        if (output == null || kind == FilmTake.Kind.LINE && duration == null) {
            return unusable(ownerId, state, "output_missing");
        }
        // Found now, the picture is drawn again by a resume; found by its clip, every resume would fail the same way.
        if (kind == FilmTake.Kind.PICTURE) {
            byte[] picture;
            try {
                picture = bytes(output);
            } catch (MediaObjectMissingException gone) {
                // Read again for a while; a file that is gone must not hold the film for ever. Any other failure of
                // the store says nothing about the file, so the next pass tries again.
                if (!state.finishedAt().plus(START_GIVEN_UP).isBefore(clock.instant())) {
                    throw gone;
                }
                LOG.warn("Made file of a film is gone: run={}", state.runId(), gone);
                return unusable(ownerId, state, "output_missing");
            }
            if (!OpeningPicture.usable(picture, FilmFrame.of(film.frame()).orElseThrow())) {
                return unusable(ownerId, state, "picture_unfit");
            }
        }
        return FilmTake.Settled.succeeded(
                new FilmTake.Output(output.bucket(), output.objectKey(), output.mime()), duration,
                state.creditsCharged());
    }

    private byte[] bytes(RunResultView.Output output) {
        try (InputStream in = media.openDownloadable(output.bucket(), output.objectKey())) {
            return in.readNBytes(MAX_PICTURE_BYTES);
        } catch (IOException e) {
            // The sweep reads it again.
            throw new UncheckedIOException(e);
        }
    }

    private static Integer duration(String stepOutput) {
        if (stepOutput == null) {
            return null;
        }
        try {
            var value = JSON.readTree(stepOutput).path("durationMs");
            return value.canConvertToInt() && value.asInt() > 0 ? value.asInt() : null;
        } catch (JacksonException text) {
            return null;
        }
    }

    static String requestKey(UUID filmId, FilmTake take) {
        return "film:" + filmId + ':' + take.kind().name() + ':' + take.itemId() + ':' + take.tryNumber();
    }
}
