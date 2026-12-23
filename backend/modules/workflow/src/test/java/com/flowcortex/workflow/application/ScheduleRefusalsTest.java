package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.application.ScheduleRefusals.Action;
import com.flowcortex.workflow.application.ScheduleRefusals.Outcome;
import com.flowcortex.workflow.application.ScheduleRefusals.PauseReason;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** One case per row of the refusal table, and the order that decides overlaps. */
class ScheduleRefusalsTest {

    private static final LocalizedMessage MESSAGE = new LocalizedMessage("workflow.notFound", "x");

    @Test
    void a503KeepsWithoutABell() {
        Outcome outcome = ScheduleRefusals.classify(
                new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, new LocalizedMessage("feature.turnedOff")));

        assertThat(outcome.action()).isEqualTo(Action.KEEP);
        assertThat(outcome.bell()).isFalse();
        assertThat(outcome.unexpected()).isFalse();
        assertThat(outcome.tag()).isEqualTo("unavailable");
    }

    @Test
    void theDailyClipLimitKeepsTheScheduleWithABell() {
        Outcome outcome = ScheduleRefusals.classify(
                new com.flowcortex.workflow.api.ClipDailyLimitException(5, java.time.Instant.EPOCH));

        assertThat(outcome.action()).isEqualTo(Action.KEEP);
        assertThat(outcome.bell()).isTrue();
        assertThat(outcome.unexpected()).isFalse();
        assertThat(outcome.tag()).isEqualTo("clip_daily_limit");
    }

    @Test
    void aBlockedClipRegionKeepsTheScheduleWithABell() {
        Outcome outcome = ScheduleRefusals.classify(new com.flowcortex.workflow.api.ClipRegionBlockedException());

        assertThat(outcome.action()).isEqualTo(Action.KEEP);
        assertThat(outcome.unexpected()).isFalse();
        assertThat(outcome.tag()).isEqualTo("clip_region_blocked");
    }

    @Test
    void insufficientCreditsKeepsWithABell() {
        Outcome outcome = ScheduleRefusals.classify(new InsufficientCreditsException(0, 10));

        assertThat(outcome.action()).isEqualTo(Action.KEEP);
        assertThat(outcome.bell()).isTrue();
        assertThat(outcome.tag()).isEqualTo("insufficient_credits");
    }

    @Test
    void notFoundPausesAsWorkflowUnavailable() {
        Outcome outcome = ScheduleRefusals.classify(new NotFoundException(MESSAGE));

        assertThat(outcome.action()).isEqualTo(Action.PAUSE);
        assertThat(outcome.reason()).isEqualTo(PauseReason.WORKFLOW_UNAVAILABLE);
        assertThat(outcome.bell()).isTrue();
    }

    @Test
    void workflowIncompletePausesAsWorkflowIncomplete() {
        Outcome outcome = ScheduleRefusals.classify(
                new UnprocessableEntityException(MESSAGE, WorkflowReadinessGuard.CODE));

        assertThat(outcome.action()).isEqualTo(Action.PAUSE);
        assertThat(outcome.reason()).isEqualTo(PauseReason.WORKFLOW_INCOMPLETE);
    }

    @Test
    void aDeliveryStepThatIsSwitchedOffOrNotConnectedPausesWithAReason() {
        List<Throwable> refusals = List.of(
                new UnprocessableEntityException(new LocalizedMessage("workflow.deliveryNotReady.slack", 1),
                        DeliveryReadinessGuard.CODE),
                new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                        new LocalizedMessage("workflow.deliveryDisabled")));

        for (Throwable refusal : refusals) {
            Outcome outcome = ScheduleRefusals.classify(refusal);

            assertThat(outcome.action()).as(refusal.toString()).isEqualTo(Action.PAUSE);
            assertThat(outcome.reason().wire()).isEqualTo("deliveryNotReady");
            assertThat(outcome.bell()).isTrue();
        }
    }

    @Test
    void uploadRejectedPausesAsTextInputOnly() {
        Outcome outcome = ScheduleRefusals.classify(new UploadRejectedException("file", MESSAGE));

        assertThat(outcome.action()).isEqualTo(Action.PAUSE);
        assertThat(outcome.reason()).isEqualTo(PauseReason.TEXT_INPUT_ONLY);
    }

    @Test
    void connectorNotOwnerPausesAsConnectorNotOwned() {
        Outcome outcome = ScheduleRefusals.classify(
                new UnprocessableEntityException(MESSAGE, ConnectorStepOwnerGuard.CODE));

        assertThat(outcome.action()).isEqualTo(Action.PAUSE);
        assertThat(outcome.reason()).isEqualTo(PauseReason.CONNECTOR_NOT_OWNED);
    }

    @Test
    void anyOtherUnprocessableKeepsWithABell() {
        Outcome outcome = ScheduleRefusals.classify(new UnprocessableEntityException(MESSAGE, "DUB_DISABLED"));

        assertThat(outcome.action()).isEqualTo(Action.KEEP);
        assertThat(outcome.bell()).isTrue();
        assertThat(outcome.tag()).isEqualTo("client");
    }

    @Test
    void aConflictKeepsWithABell() {
        Outcome outcome = ScheduleRefusals.classify(new ConflictException(MESSAGE));

        assertThat(outcome.action()).isEqualTo(Action.KEEP);
        assertThat(outcome.bell()).isTrue();
    }

    @Test
    void a4xxStatusKeepsWithABell() {
        Outcome outcome = ScheduleRefusals.classify(new LocalizedStatusException(HttpStatus.BAD_REQUEST, MESSAGE));

        assertThat(outcome.action()).isEqualTo(Action.KEEP);
        assertThat(outcome.bell()).isTrue();
        assertThat(outcome.tag()).isEqualTo("client");
    }

    @Test
    void aRuntimeExceptionKeepsWithoutABellAndIsAnError() {
        Outcome outcome = ScheduleRefusals.classify(new IllegalStateException("boom"));

        assertThat(outcome.action()).isEqualTo(Action.KEEP);
        assertThat(outcome.bell()).isFalse();
        assertThat(outcome.unexpected()).isTrue();
    }

    @Test
    void a503WinsOverTheGeneric4xxRow() {
        Outcome outcome = ScheduleRefusals.classify(
                new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, MESSAGE));

        assertThat(outcome.bell()).isFalse();
        assertThat(outcome.tag()).isEqualTo("unavailable");
    }

    @Test
    void theSameWorkflowIncompleteCodeUnder4xxPauses() {
        // The specific rows sit above the generic client row, so an incomplete workflow is not just a "client" refusal.
        Outcome outcome = ScheduleRefusals.classify(
                new UnprocessableEntityException(MESSAGE, WorkflowReadinessGuard.CODE));

        assertThat(outcome.tag()).isEqualTo("workflowIncomplete");
    }

    @Test
    void everyPauseReasonIsInTheMigrationCheckList() {
        List<String> allowed = List.of("workflowUnavailable", "workflowIncomplete", "textInputOnly",
                "connectorNotOwned", "deliveryNotReady", "ruleInvalid");

        assertThat(Arrays.stream(PauseReason.values()).map(PauseReason::wire)).containsExactlyElementsOf(allowed);
    }
}
