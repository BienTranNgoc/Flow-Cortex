package com.flowcortex.workflow.application;

import com.flowcortex.workflow.application.ScheduleFireErrors.Described;
import com.flowcortex.workflow.application.ScheduleRefusals.Action;
import com.flowcortex.workflow.application.ScheduleRefusals.Outcome;
import com.flowcortex.workflow.application.ScheduleRefusals.PauseReason;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowSchedule;
import com.flowcortex.workflow.infrastructure.ScheduleFireRepository;
import com.flowcortex.workflow.infrastructure.ScheduleFireRepository.StaleFire;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowScheduleRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The writes of the schedule tick, each one transaction. The claim moves the cursor and records the fire together;
 * an outcome marks the fire failed, pauses the schedule when it must and publishes the bell in one transaction, so
 * the bell is stored only if the writes it reports commit. The run start itself happens outside all of them.
 */
@Component
class ScheduleClaims {

    private static final Logger LOG = LoggerFactory.getLogger(ScheduleClaims.class);

    /** A claimed slot: the fire recorded for it, the run request key and the cursor the claim wrote. */
    record Claimed(UUID fireId, String requestKey, Instant next) {
    }

    private final WorkflowScheduleRepository schedules;
    private final ScheduleFireRepository fires;
    private final ScheduleFires scheduleFires;
    private final WorkflowRepository workflows;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;

    ScheduleClaims(WorkflowScheduleRepository schedules, ScheduleFireRepository fires, ScheduleFires scheduleFires,
            WorkflowRepository workflows, ApplicationEventPublisher events,
            PlatformTransactionManager transactionManager) {
        this.schedules = schedules;
        this.fires = fires;
        this.scheduleFires = scheduleFires;
        this.workflows = workflows;
        this.events = events;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * Moves the cursor of {@code row} to {@code next} and records the {@code scheduled} fire of the slot it held,
     * in one transaction. Empty when another writer got there first (the cursor or the status changed, or the slot
     * already has a fire); nothing is recorded then. A slot that already has a fire is moved past, so the row does
     * not stay due for ever.
     */
    Optional<Claimed> claim(WorkflowSchedule row, Instant next, Instant now) {
        Instant slot = row.getNextRunAt();
        UUID fireId = UUID.randomUUID();
        String requestKey = ScheduleRequestKeys.scheduled(row.getId(), slot);
        try {
            return Optional.ofNullable(transaction.execute(status -> {
                if (schedules.claim(row.getId(), slot, next, now) == 0) {
                    return null;
                }
                if (fires.recordScheduled(fireId, row.getId(), row.getOwnerId(), slot, requestKey, now) == 0) {
                    status.setRollbackOnly();
                    return null;
                }
                return new Claimed(fireId, requestKey, next);
            }));
        } catch (DataIntegrityViolationException duplicateSlot) {
            LOG.warn("schedule.tick slot already fired schedule={}; moving past it", row.getId());
            advance(row, next, now);
            return Optional.empty();
        }
    }

    /** The claim without a fire, for an owner who may not have work started; {@code false} when it lost. */
    boolean advance(WorkflowSchedule row, Instant next, Instant now) {
        return schedules.advance(row.getId(), row.getNextRunAt(), next, now) == 1;
    }

    void started(UUID fireId) {
        scheduleFires.markStarted(fireId);
    }

    /**
     * Records a refused start: the fire fails, the schedule pauses when the outcome says so and the cursor is
     * still the claimed one, and the bell rings, all in one transaction.
     *
     * @return {@code true} when the schedule was paused by this call
     */
    boolean refused(WorkflowSchedule row, Claimed claimed, Outcome outcome, Described failure, Instant now) {
        Boolean paused = transaction.execute(status -> {
            scheduleFires.markFailed(claimed.fireId(), failure);
            if (outcome.action() == Action.PAUSE) {
                boolean applied = schedules.pauseRefused(row.getId(), claimed.next(), outcome.reason().wire(), now) == 1;
                if (applied) {
                    events.publishEvent(ScheduleNotices.paused(row.getOwnerId(), claimed.fireId().toString(),
                            outcome.reason(), workflowName(row.getWorkflowId(), outcome.reason())));
                }
                return applied;
            }
            if (outcome.bell()) {
                events.publishEvent(ScheduleNotices.failed(row.getOwnerId(), claimed.fireId(),
                        workflowName(row.getWorkflowId(), null)));
            }
            return false;
        });
        return Boolean.TRUE.equals(paused);
    }

    /**
     * Pauses a schedule whose next fire cannot be computed, only while its cursor is still the one read, and rings
     * the bell when {@code notify} (not for an owner who may not have work started). No fire is recorded.
     *
     * @return {@code false} when the member changed the schedule meanwhile
     */
    boolean pauseRuleInvalid(WorkflowSchedule row, boolean notify, Instant now) {
        Boolean paused = transaction.execute(status -> {
            boolean applied = schedules.pauseRefused(row.getId(), row.getNextRunAt(),
                    PauseReason.RULE_INVALID.wire(), now) == 1;
            if (applied && notify) {
                String slot = "slot:" + row.getId() + ":" + row.getNextRunAt().toEpochMilli();
                events.publishEvent(ScheduleNotices.paused(row.getOwnerId(), slot, PauseReason.RULE_INVALID,
                        workflowName(row.getWorkflowId(), PauseReason.RULE_INVALID)));
            }
            return applied;
        });
        return Boolean.TRUE.equals(paused);
    }

    /** Fails the stuck scheduled fires older than {@code cutoff} and rings one bell for each. */
    int failInterrupted(Instant cutoff) {
        Integer failed = transaction.execute(status -> {
            List<StaleFire> stale = fires.failStale(cutoff);
            for (StaleFire fire : stale) {
                events.publishEvent(ScheduleNotices.interrupted(fire.ownerId(), fire.id(),
                        workflowName(fire.workflowId(), null)));
            }
            return stale.size();
        });
        return failed == null ? 0 : failed;
    }

    private String workflowName(UUID workflowId, PauseReason reason) {
        if (reason == PauseReason.WORKFLOW_UNAVAILABLE) {
            return "";
        }
        return workflows.findById(workflowId).map(Workflow::getName).orElse("");
    }
}
