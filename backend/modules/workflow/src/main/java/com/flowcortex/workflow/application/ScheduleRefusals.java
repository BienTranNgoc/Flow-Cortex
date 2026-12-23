package com.flowcortex.workflow.application;

import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.ClipDailyLimitException;
import com.flowcortex.workflow.api.ClipRegionBlockedException;
import java.util.List;
import java.util.function.Predicate;
import org.springframework.http.HttpStatus;

/**
 * Decides what a refused scheduled start does to the schedule. An ordered table: the first row that matches names
 * the outcome, so one place decides and the tick body holds no {@code if} chain. A refusal only the member can cure
 * pauses the schedule with a reason; a transient or purely financial one keeps it and its next slot.
 */
final class ScheduleRefusals {

    /** What happens to the schedule. */
    enum Action {
        /** The schedule stays active with the next slot the claim wrote. */
        KEEP,
        /** The schedule is paused with {@link Outcome#reason()}. */
        PAUSE
    }

    /** The system pause reasons; the wire strings are the ones {@code ck_workflow_schedule_pause_reason} allows. */
    enum PauseReason {
        WORKFLOW_UNAVAILABLE("workflowUnavailable"),
        WORKFLOW_INCOMPLETE("workflowIncomplete"),
        TEXT_INPUT_ONLY("textInputOnly"),
        CONNECTOR_NOT_OWNED("connectorNotOwned"),
        DELIVERY_NOT_READY("deliveryNotReady"),
        RULE_INVALID("ruleInvalid");

        private final String wire;

        PauseReason(String wire) {
            this.wire = wire;
        }

        String wire() {
            return wire;
        }
    }

    /**
     * @param reason set for {@link Action#PAUSE}
     * @param bell whether the member's bell rings
     * @param unexpected a failure no row names: logged at ERROR and counted {@code error}
     * @param tag the fixed word the metric carries as {@code reason}
     */
    record Outcome(Action action, PauseReason reason, boolean bell, boolean unexpected, String tag) {
    }

    private record Rule(Predicate<Throwable> applies, Outcome outcome) {
    }

    private static final List<Rule> RULES = List.of(
            new Rule(ScheduleRefusals::isDeliveryNotReady, pause(PauseReason.DELIVERY_NOT_READY)),
            new Rule(ScheduleRefusals::isUnavailable, keep(false, "unavailable")),
            new Rule(error -> error instanceof InsufficientCreditsException, keep(true, "insufficient_credits")),
            new Rule(error -> error instanceof ClipDailyLimitException, keep(true, "clip_daily_limit")),
            new Rule(error -> error instanceof ClipRegionBlockedException, keep(false, "clip_region_blocked")),
            new Rule(error -> error instanceof NotFoundException, pause(PauseReason.WORKFLOW_UNAVAILABLE)),
            new Rule(error -> hasCode(error, WorkflowReadinessGuard.CODE), pause(PauseReason.WORKFLOW_INCOMPLETE)),
            new Rule(error -> error instanceof UploadRejectedException, pause(PauseReason.TEXT_INPUT_ONLY)),
            new Rule(error -> hasCode(error, ConnectorStepOwnerGuard.CODE), pause(PauseReason.CONNECTOR_NOT_OWNED)),
            new Rule(ScheduleRefusals::isClientRefusal, keep(true, "client")));

    private static final Outcome UNEXPECTED = new Outcome(Action.KEEP, null, false, true, "error");

    private ScheduleRefusals() {
    }

    static Outcome classify(Throwable refusal) {
        for (Rule rule : RULES) {
            if (rule.applies().test(refusal)) {
                return rule.outcome();
            }
        }
        return UNEXPECTED;
    }

    private static Outcome keep(boolean bell, String tag) {
        return new Outcome(Action.KEEP, null, bell, false, tag);
    }

    private static Outcome pause(PauseReason reason) {
        return new Outcome(Action.PAUSE, reason, true, false, reason.wire());
    }

    /** A channel that is switched off is a 503 like any other, but no later slot sends anything until it is back. */
    private static boolean isDeliveryNotReady(Throwable error) {
        return hasCode(error, DeliveryReadinessGuard.CODE)
                || error instanceof LocalizedStatusException status
                        && DeliveryStepExecutor.SWITCHED_OFF.equals(status.getDetailMessageCode());
    }

    private static boolean isUnavailable(Throwable error) {
        return error instanceof LocalizedStatusException status
                && status.getStatusCode().isSameCodeAs(HttpStatus.SERVICE_UNAVAILABLE);
    }

    private static boolean hasCode(Throwable error, String code) {
        return error instanceof UnprocessableEntityException refused && code.equals(refused.getCode());
    }

    private static boolean isClientRefusal(Throwable error) {
        return error instanceof UnprocessableEntityException || error instanceof ConflictException
                || error instanceof LocalizedStatusException status && status.getStatusCode().is4xxClientError();
    }
}
