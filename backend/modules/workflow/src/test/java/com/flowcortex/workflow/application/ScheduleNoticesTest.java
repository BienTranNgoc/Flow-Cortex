package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.notification.api.NotificationRequested;
import com.flowcortex.workflow.application.ScheduleRefusals.PauseReason;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ScheduleNoticesTest {

    private final UUID owner = UUID.randomUUID();
    private final UUID fire = UUID.randomUUID();

    @Test
    void pausedEventUsesTheReasonBodyCode() {
        NotificationRequested event = ScheduleNotices.paused(owner, fire.toString(), PauseReason.TEXT_INPUT_ONLY, "Daily");

        assertThat(event.type()).isEqualTo("schedule_paused");
        assertThat(event.titleCode()).isEqualTo("notification.schedule.paused.title");
        assertThat(event.bodyCode()).isEqualTo("notification.schedule.paused.textInputOnly.body");
        assertThat(event.memberId()).isEqualTo(owner);
    }

    @Test
    void workflowUnavailableCarriesNoWorkflowName() {
        assertThat(ScheduleNotices.paused(owner, fire.toString(), PauseReason.WORKFLOW_UNAVAILABLE, "Secret").args())
                .isEmpty();
    }

    @Test
    void otherReasonsCarryTheNameAsFirstArgument() {
        for (PauseReason reason : PauseReason.values()) {
            if (reason != PauseReason.WORKFLOW_UNAVAILABLE) {
                assertThat(ScheduleNotices.paused(owner, fire.toString(), reason, "Daily").args())
                        .containsExactly("Daily");
            }
        }
    }

    @Test
    void failedEventUsesTheFailedCodes() {
        NotificationRequested event = ScheduleNotices.failed(owner, fire, "Daily");

        assertThat(event.type()).isEqualTo("schedule_failed");
        assertThat(event.titleCode()).isEqualTo("notification.schedule.failed.title");
        assertThat(event.bodyCode()).isEqualTo("notification.schedule.failed.body");
        assertThat(event.args()).containsExactly("Daily");
    }

    @Test
    void interruptedEventUsesTheInterruptedBody() {
        NotificationRequested event = ScheduleNotices.interrupted(owner, fire, "Daily");

        assertThat(event.type()).isEqualTo("schedule_failed");
        assertThat(event.titleCode()).isEqualTo("notification.schedule.failed.title");
        assertThat(event.bodyCode()).isEqualTo("notification.schedule.interrupted.body");
    }

    @Test
    void theIdIsStableForOneFireAndKind() {
        assertThat(ScheduleNotices.failed(owner, fire, "A").id()).isEqualTo(ScheduleNotices.failed(owner, fire, "B").id());
    }

    @Test
    void theIdDiffersByKind() {
        assertThat(ScheduleNotices.failed(owner, fire, "A").id()).isNotEqualTo(ScheduleNotices.interrupted(owner, fire, "A").id());
    }

    @Test
    void aLongNameIsNotRejected() {
        NotificationRequested event = ScheduleNotices.failed(owner, fire, "x".repeat(300));

        assertThat(((String) event.args().getFirst()).length()).isLessThanOrEqualTo(200);
    }

    @Test
    void linkIsTheSchedulesList() {
        assertThat(ScheduleNotices.failed(owner, fire, "A").link()).isEqualTo("/runs/schedules");
    }
}
