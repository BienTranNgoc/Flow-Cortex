package com.flowcortex.workflow.application;

import com.flowcortex.user.api.BackgroundWorkGate;
import com.flowcortex.workflow.api.WorkflowRunService;
import com.flowcortex.workflow.application.ScheduleClaims.Claimed;
import com.flowcortex.workflow.application.ScheduleFireErrors.Described;
import com.flowcortex.workflow.application.ScheduleRefusals.Outcome;
import com.flowcortex.workflow.application.ScheduleRefusals.PauseReason;
import com.flowcortex.workflow.domain.WorkflowSchedule;
import com.flowcortex.workflow.infrastructure.ScheduleFireRepository;
import com.flowcortex.workflow.infrastructure.WorkflowScheduleRepository;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * One pass of the schedule tick: starts a run for every due schedule, once, as the schedule's owner.
 *
 * <p>A due schedule is claimed by one conditional write on its cursor, recorded with its {@code scheduled} fire
 * in one transaction (the cursor equality is the mutual exclusion between instances and against a member's own
 * edit), then the run starts outside any transaction under a key per slot. A schedule overdue by any time fires
 * once and moves to the first slot after now; missed slots are never replayed. Each schedule is handled in its own
 * {@code try}, so one failure never stops the others. Fires stuck {@code starting} are healed or failed first.
 *
 * <p>shortcut: the due scan has no offset, so a persistent failure on a full batch of rows that stay due holds the
 * pass to those rows until the next pass; move to a keyset cursor if that is ever seen.
 */
@Component
class ScheduleTick {

    static final int BATCH = 200;
    static final int MAX_ROWS = 1000;
    static final Duration BUDGET = Duration.ofMinutes(4);
    static final Duration STALE_AFTER = Duration.ofMinutes(10);
    static final Duration OVERDUE_AFTER = Duration.ofMinutes(5);

    private static final Logger LOG = LoggerFactory.getLogger(ScheduleTick.class);

    /** What the pass does with one due schedule. */
    enum Kind { INACTIVE, CLAIMABLE, RULE_INVALID }

    /**
     * @param next the first slot after now; {@code null} when the rule cannot be computed
     */
    record Planned(WorkflowSchedule row, Kind kind, Instant next) {
    }

    /** The pure part of a pass: which due rows may be claimed and the slot each moves to. */
    static final class Plan {

        private Plan() {
        }

        /** Keeps the input order; {@code allowed} holds the owners the gate answered for. */
        static List<Planned> of(List<WorkflowSchedule> due, Set<UUID> allowed, Instant now) {
            List<Planned> planned = new ArrayList<>(due.size());
            for (WorkflowSchedule row : due) {
                Instant next = nextSlot(row, now);
                Kind kind = !allowed.contains(row.getOwnerId()) ? Kind.INACTIVE
                        : next == null ? Kind.RULE_INVALID : Kind.CLAIMABLE;
                planned.add(new Planned(row, kind, next));
            }
            return planned;
        }

        private static Instant nextSlot(WorkflowSchedule row, Instant now) {
            try {
                return ScheduleClock.next(row.getFrequency(), toInt(row.getDayOfWeek()), toInt(row.getDayOfMonth()),
                        row.getLocalTime(), ZoneId.of(row.getTimeZone()), now);
            } catch (IllegalArgumentException | DateTimeException invalidRule) {
                return null;
            }
        }

        private static Integer toInt(Short value) {
            return value == null ? null : value.intValue();
        }
    }

    private static final class Tally {
        int due;
        int started;
        int refused;
        int paused;
        int skipped;
        int lost;
        int error;

        int handled() {
            return started + refused + paused + skipped + lost + error;
        }
    }

    private final WorkflowScheduleRepository schedules;
    private final ScheduleFireRepository fires;
    private final ScheduleClaims claims;
    private final BackgroundWorkGate gate;
    private final WorkflowRunService runs;
    private final ScheduleTelemetry telemetry;
    private final Clock clock;
    private final int batch;
    private final int maxRows;
    private final Duration budget;

    @Autowired
    ScheduleTick(WorkflowScheduleRepository schedules, ScheduleFireRepository fires, ScheduleClaims claims,
            BackgroundWorkGate gate, WorkflowRunService runs, ScheduleTelemetry telemetry, Clock clock) {
        this(schedules, fires, claims, gate, runs, telemetry, clock, BATCH, MAX_ROWS, BUDGET);
    }

    ScheduleTick(WorkflowScheduleRepository schedules, ScheduleFireRepository fires, ScheduleClaims claims,
            BackgroundWorkGate gate, WorkflowRunService runs, ScheduleTelemetry telemetry, Clock clock, int batch,
            int maxRows, Duration budget) {
        this.schedules = schedules;
        this.fires = fires;
        this.claims = claims;
        this.gate = gate;
        this.runs = runs;
        this.telemetry = telemetry;
        this.clock = clock;
        this.batch = batch;
        this.maxRows = maxRows;
        this.budget = budget;
    }

    void pass() {
        long startedNanos = System.nanoTime();
        Instant begin = clock.instant();
        Tally tally = new Tally();
        boolean failed = !sweepStuckFires(begin);
        try {
            scan(begin, tally);
        } catch (RuntimeException scanFailure) {
            failed = true;
            LOG.error("schedule.tick pass failed; the schedules it did not reach stay due", scanFailure);
        }
        long overdue = countOverdue(begin);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - startedNanos);
        telemetry.pass(failed ? "error" : "ok", elapsed);
        String line = "schedule.tick due={} started={} refused={} paused={} skipped={} lost={} error={} overdue={} ms={}";
        Object[] fields = {tally.due, tally.started, tally.refused, tally.paused, tally.skipped, tally.lost,
                tally.error, overdue, elapsed.toMillis()};
        if (tally.handled() > 0 || failed) {
            LOG.info(line, fields);
        } else {
            LOG.debug(line, fields);
        }
    }

    private boolean sweepStuckFires(Instant now) {
        try {
            fires.healStarted();
            claims.failInterrupted(now.minus(STALE_AFTER));
            return true;
        } catch (RuntimeException sweepFailure) {
            LOG.warn("schedule.tick stuck-fire sweep failed", sweepFailure);
            return false;
        }
    }

    private long countOverdue(Instant now) {
        try {
            long overdue = schedules.countOverdue(now.minus(OVERDUE_AFTER));
            telemetry.overdue(overdue);
            return overdue;
        } catch (RuntimeException countFailure) {
            LOG.warn("schedule.tick overdue count failed", countFailure);
            return -1;
        }
    }

    /** Reads due batches until one is short, the row cap is reached or the budget is spent. */
    private void scan(Instant begin, Tally tally) {
        Set<UUID> seen = new HashSet<>();
        boolean more = true;
        while (more && seen.size() < maxRows && withinBudget(begin)) {
            Instant now = clock.instant();
            List<WorkflowSchedule> page = schedules.findDue(now, batch);
            more = page.size() == batch;
            List<WorkflowSchedule> fresh = page.stream().filter(row -> !seen.contains(row.getId()))
                    .limit(maxRows - seen.size()).toList();
            if (fresh.isEmpty()) {
                return;
            }
            tally.due += fresh.size();
            Set<UUID> allowed = gate.allowed(fresh.stream().map(WorkflowSchedule::getOwnerId).distinct().toList());
            for (Planned planned : Plan.of(fresh, allowed, now)) {
                if (!withinBudget(begin)) {
                    return;
                }
                seen.add(planned.row().getId());
                try {
                    handle(planned, tally, now);
                } catch (RuntimeException rowFailure) {
                    tally.error++;
                    telemetry.fired("error", "none");
                    LOG.error("schedule.tick schedule={} failed: {}", planned.row().getId(),
                            rowFailure.getClass().getSimpleName(), rowFailure);
                }
            }
        }
    }

    private boolean withinBudget(Instant begin) {
        return Duration.between(begin, clock.instant()).compareTo(budget) < 0;
    }

    private void handle(Planned planned, Tally tally, Instant now) {
        WorkflowSchedule row = planned.row();
        switch (planned.kind()) {
            case INACTIVE -> {
                if (planned.next() == null) {
                    // No slot to move to, so the row would stay due for ever: pause it, with no bell (the owner
                    // may not have work started) and no fire.
                    pauseRuleInvalid(row, false, tally, now);
                    return;
                }
                if (!claims.advance(row, planned.next(), now)) {
                    lost(tally);
                    return;
                }
                tally.skipped++;
                telemetry.fired("skipped", "inactive_owner");
            }
            case RULE_INVALID -> pauseRuleInvalid(row, true, tally, now);
            default -> claimAndStart(row, planned.next(), tally, now);
        }
    }

    private void pauseRuleInvalid(WorkflowSchedule row, boolean notify, Tally tally, Instant now) {
        if (!claims.pauseRuleInvalid(row, notify, now)) {
            lost(tally);
            return;
        }
        tally.paused++;
        telemetry.fired("paused", PauseReason.RULE_INVALID.wire());
        LOG.warn("schedule.tick schedule={} paused reason={}", row.getId(), PauseReason.RULE_INVALID.wire());
    }

    private void claimAndStart(WorkflowSchedule row, Instant next, Tally tally, Instant now) {
        Claimed claimed = claims.claim(row, next, now).orElse(null);
        if (claimed == null) {
            lost(tally);
            return;
        }
        telemetry.lag(row.getNextRunAt(), now);
        try {
            StoredInputStart.start(runs, row.getOwnerId(), row.getWorkflowId(), row.getInput(), row.isFormInput(),
                    row.isAcknowledgeCost(), claimed.requestKey());
        } catch (RuntimeException refusal) {
            refuse(row, claimed, refusal, tally, now);
            return;
        }
        tally.started++;
        telemetry.fired("started", "none");
        try {
            claims.started(claimed.fireId());
        } catch (RuntimeException recording) {
            // The run exists; the history and the stuck-fire sweep find it through the request key.
            LOG.warn("schedule.tick fire={} could not be marked started", claimed.fireId(), recording);
        }
    }

    private void refuse(WorkflowSchedule row, Claimed claimed, RuntimeException refusal, Tally tally, Instant now) {
        Outcome outcome = ScheduleRefusals.classify(refusal);
        Described failure = ScheduleFireErrors.describe(refusal);
        boolean paused = claims.refused(row, claimed, outcome, failure, now);
        if (outcome.unexpected()) {
            tally.error++;
            telemetry.fired("error", "none");
            LOG.error("schedule.tick schedule={} start failed unexpectedly", row.getId(), refusal);
        } else if (paused) {
            tally.paused++;
            telemetry.fired("paused", outcome.tag());
            LOG.warn("schedule.tick schedule={} paused reason={}", row.getId(), outcome.tag());
        } else {
            tally.refused++;
            telemetry.fired("refused", outcome.tag());
            LOG.info("schedule.tick schedule={} refused reason={}", row.getId(), outcome.tag());
        }
    }

    private void lost(Tally tally) {
        tally.lost++;
        telemetry.fired("lost", "none");
    }
}
