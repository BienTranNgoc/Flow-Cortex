package com.flowcortex.film.application;

import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.film.domain.Film;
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
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Takes a written film one step further: ends the tries whose runs ended and starts what may start next. It holds no
 * lock and may run twice at once, also on two servers: a try is taken by a conditional write, and its run's request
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

    private final FilmStore store;
    private final SystemRuns runs;
    private final FilmPrices prices;
    private final FilmProperties properties;
    private final MediaJobs media;
    private final Clock clock;

    FilmDriver(FilmStore store, SystemRuns runs, FilmPrices prices, FilmProperties properties, MediaJobs media,
            Clock clock) {
        this.store = store;
        this.runs = runs;
        this.prices = prices;
        this.properties = properties;
        this.media = media;
        this.clock = clock;
    }

    void advance(UUID filmId) {
        Film film = store.find(filmId).orElse(null);
        if (film == null || film.scriptState() != Film.ScriptState.WRITTEN) {
            return;
        }
        Film.Content content = store.content(film);
        // Also a try given up by one server while another was starting its run: that run is paid for, so it is read.
        List<FilmTake> unsettled = content.takes().stream().filter(FilmSituation::unsettled).toList();
        if (!unsettled.isEmpty()) {
            for (FilmTake take : unsettled) {
                if (take.runId() != null) {
                    settle(film, take);
                } else {
                    start(content, take, prices.remaining(content, take.kind().ofShoot(), true));
                }
            }
            film = store.find(filmId).orElseThrow();
            content = store.content(film);
        }
        boolean shoot = film.shootStartedAt() != null;
        Long price = prices.remaining(content, shoot, true);
        FilmSituation now = FilmSituation.of(content, shoot ? null : price, shoot ? price : null);
        switch (now.move()) {
            case START -> {
                Item item = now.next();
                int number = FilmSituation.newest(content, item).map(take -> take.tryNumber() + 1).orElse(1);
                // A clip above the limit of all films is not taken: the film stays moving and a later pass asks again.
                Optional<UUID> taking = item.kind() == FilmTake.Kind.CLIP
                        ? store.startClip(filmId, item.id(), number, properties.clipsAtOnce(), clock.instant())
                        : store.startTake(filmId, item.kind(), item.id(), number, clock.instant());
                if (taking.isPresent()) {
                    Film.Content taken = store.content(film);
                    start(taken, FilmSituation.newest(taken, item).orElseThrow(), price);
                }
            }
            case REST -> {
                // A price the engine could not give for now is no reason to leave the film, and neither is a run
                // still to be read.
                if (price != null && content.takes().stream().noneMatch(FilmSituation::unsettled)) {
                    store.rest(filmId, film.updatedAt());
                }
            }
            default -> {
                // Waiting for a run, or for the script.
            }
        }
    }

    /**
     * Starts the run of a taken try, or finds the one a crash left without its id. {@code remaining} is what the
     * try's stage still costs.
     */
    private void start(Film.Content content, FilmTake take, Long remaining) {
        Film film = content.film();
        Item item = new Item(take.kind(), take.itemId());
        boolean shoot = take.kind().ofShoot();
        try {
            SystemRunRequest request = FilmRunRequests.of(content, item, take.id(), properties.voices());
            // A price that is no longer covered still finds a run already started, and starts no new one.
            long agreed = -1;
            if (FilmSituation.covered(content, shoot, remaining)) {
                agreed = runs.quote(film.ownerId(), request).totalCredits();
            }
            try {
                UUID runId = runs.start(film.ownerId(), request, agreed, requestKey(film.id(), take)).id();
                store.takeRunning(take.id(), runId, clock.instant());
            } catch (ConflictException changed) {
                if (agreed < 0 && remaining != null) {
                    fail(take, "price_changed");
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
            case "completed" -> succeeded(film.ownerId(), take.kind(), state);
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

    private FilmTake.Settled succeeded(UUID ownerId, FilmTake.Kind kind, SystemRunState state) {
        // The item is what the run's last step made.
        SystemRunState.Step last = state.steps().getLast();
        RunResultView.Output output = last.outputs().stream()
                .filter(it -> switch (kind) {
                    case CHARACTER, PLACE, PICTURE -> it.name().startsWith("image-");
                    case LINE -> it.name().equals("speech.wav");
                    case CLIP -> it.name().equals("clip.mp4");
                    case TRACK -> it.name().equals("timeline.mp3");
                    case CUT -> it.name().equals("video.mp4");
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
            if (!OpeningPicture.usable(picture)) {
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
