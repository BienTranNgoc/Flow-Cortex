package com.flowcortex.film.application;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.SceneCheck;
import com.flowcortex.film.domain.SceneCheck.Finding;
import com.flowcortex.film.domain.SceneCheck.Judgement;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.film.infrastructure.SceneCheckStore;
import com.flowcortex.llm.api.LlmTextCosts;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.RunResultView;
import com.flowcortex.workflow.api.SystemRunState;
import com.flowcortex.workflow.api.SystemRuns;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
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
 * Carries the checks a member asked for: a free run takes frames of the clip, then a model is asked once. It writes to
 * the check alone, never to the film or a try of it. Any step may be done twice at once, also on two servers: a run's
 * request key names the ask, and the model is asked under a claim only one caller holds.
 */
@Component
class SceneCheckWork {

    private static final Logger LOG = LoggerFactory.getLogger(SceneCheckWork.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** How many clips of all films a model is asked about at once. */
    private static final int JUDGED_AT_ONCE = 4;
    /** With the call's own deadline this is less than a claim is kept. */
    private static final Duration PICTURES_WITHIN = Duration.ofSeconds(60);

    /** A clip whose frames are taken. */
    record Ready(Film.Content content, FilmTake clip, SceneCheck check, RunResultView.Output frames) {
    }

    private final FilmStore films;
    private final SceneCheckStore checks;
    private final SceneJudge judge;
    private final SystemRuns runs;
    private final LlmTextCosts costs;
    private final Clock clock;

    SceneCheckWork(FilmStore films, SceneCheckStore checks, SceneJudge judge, SystemRuns runs, LlmTextCosts costs,
            Clock clock) {
        this.films = films;
        this.checks = checks;
        this.judge = judge;
        this.runs = runs;
        this.costs = costs;
        this.clock = clock;
    }

    /** Takes the open checks of the film one step on, some at once, and gives those to be judged now. */
    List<Ready> advance(UUID filmId) {
        Film.Content content = films.read(filmId).orElse(null);
        if (content == null || content.film().deletedAt() != null) {
            return List.of();
        }
        List<Ready> ready = new ArrayList<>();
        int underWay = 0;
        for (SceneCheck check : SceneCheck.open(content)) {
            if (underWay == SceneCheck.AT_ONCE) {
                break;
            }
            // One that is out of time holds no place; the sweep ends it.
            if (!check.late(clock.instant()) && step(content, check, ready)) {
                underWay++;
            }
        }
        return ready;
    }

    /**
     * One step of a check; false when it is not under way after it: it ended, or the step failed. A failed one is
     * tried again by a later pass until it is too late, and must not keep the others waiting until then.
     */
    private boolean step(Film.Content content, SceneCheck check, List<Ready> ready) {
        try {
            if (check.lost(clock.instant())) {
                return ended(check, "judge_lost");
            }
            if (check.runId() == null) {
                return start(content, check);
            }
            return !check.claimable(clock.instant()) || frames(content, check, ready);
        } catch (RuntimeException e) {
            // Without its message, which may hold words of the member.
            LOG.warn("Check of a clip failed for now: take={} error={}", check.takeId(), e.getClass().getName());
            return false;
        }
    }

    private boolean ended(SceneCheck check, String code) {
        checks.end(check, code, clock.instant());
        return false;
    }

    /** Starts the run that takes the frames, or finds the one a crash left without its id. */
    private boolean start(Film.Content content, SceneCheck check) {
        Film film = content.film();
        String key = "film:" + film.id() + ":CHECK:" + check.takeId() + ":" + check.askedAt().toEpochMilli();
        try {
            // Agreed at nothing: a run that has a price is refused and never charged.
            checks.running(check, runs.start(film.ownerId(), FilmRunRequests.frames(content, clip(content, check)), 0,
                    key).id());
            return true;
        } catch (ConflictException priced) {
            return ended(check, "price_changed");
        } catch (NotFoundException gone) {
            return ended(check, "source_missing");
        }
    }

    /** Reads the run that takes the frames: once it ended there are frames to judge, a finding or a trouble. */
    private boolean frames(Film.Content content, SceneCheck check, List<Ready> ready) {
        SystemRunState state = runs.states(content.film().ownerId(), List.of(check.runId())).stream().findFirst()
                .orElse(null);
        if (state == null) {
            return ended(check, "run_missing");
        }
        return switch (state.status()) {
            case "completed" -> taken(content, check, state, ready);
            case "error", "cancelled" ->
                    ended(check, state.failureCode() == null ? "run_failed" : state.failureCode());
            default -> true;
        };
    }

    private boolean taken(Film.Content content, SceneCheck check, SystemRunState state, List<Ready> ready) {
        SystemRunState.Step step = state.steps().isEmpty() ? null : state.steps().getLast();
        int frames = step == null ? -1 : count(step.output());
        if (frames == 0 || frames == 1) {
            // Only the worker says so, after it read the clip to its end.
            checks.found(check, List.of(Finding.NO_PICTURE), SceneJudge.RULES, clock.instant());
            return false;
        }
        Optional<RunResultView.Output> file = step == null ? Optional.empty() : step.outputs().stream().findFirst();
        if (frames < 0 || file.isEmpty()) {
            return ended(check, "output_unreadable");
        }
        ready.add(new Ready(content, clip(content, check), check, file.get()));
        return true;
    }

    /** How many frames the worker took, or -1 when it does not say. */
    private static int count(String output) {
        try {
            JsonNode frames = output == null ? null : JSON.readTree(output).path("frames");
            return frames != null && frames.isInt() ? frames.intValue() : -1;
        } catch (JacksonException text) {
            return -1;
        }
    }

    /**
     * Has the model look at the clip and stores what it says; true when the check ended. False when another caller is at
     * it, too many clips are looked at or the server stops: the claim then runs out and the check is taken up again.
     */
    boolean judge(Ready ready) {
        SceneCheck check = ready.check();
        UUID claim = UUID.randomUUID();
        Instant claimed = clock.instant();
        if (!checks.claim(check, claim, JUDGED_AT_ONCE, claimed)) {
            return false;
        }
        Judgement judgement = judge.judge(ready.content(), ready.clip(), ready.frames(),
                claimed.plus(PICTURES_WITHIN));
        if (judgement.findings() == null && Thread.currentThread().isInterrupted()) {
            return false;
        }
        Instant now = clock.instant();
        boolean stored = checks.judged(ready.content().film().ownerId(), check, claim, judgement, SceneJudge.RULES,
                credits(judgement), FilmCheckSettings.day(now), now);
        LOG.info("Clip checked: take={} model={} findings={} unknown={} stored={}", check.takeId(),
                judgement.model(), judgement.findings(), judgement.unknownCode(), stored);
        return stored;
    }

    /** What the tokens cost now. A price that cannot be had must not lose the answer that was paid for. */
    private BigDecimal credits(Judgement judgement) {
        if (judgement.model() == null) {
            return BigDecimal.ZERO;
        }
        try {
            return costs.credits(judgement.model(), judgement.inputTokens(), judgement.outputTokens())
                    .orElse(BigDecimal.ZERO);
        } catch (RuntimeException e) {
            LOG.warn("Tokens of a check have no price: model={}", judgement.model(), e);
            return BigDecimal.ZERO;
        }
    }

    private static FilmTake clip(Film.Content content, SceneCheck check) {
        return content.takes().stream().filter(take -> take.id().equals(check.takeId())).findFirst().orElseThrow();
    }
}
