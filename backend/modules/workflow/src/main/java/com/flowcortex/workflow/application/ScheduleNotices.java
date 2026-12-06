package com.flowcortex.workflow.application;

import com.flowcortex.notification.api.NotificationRequested;
import com.flowcortex.workflow.application.ScheduleRefusals.PauseReason;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/**
 * Builds the in-app notices of the schedule tick. The id is derived from what the notice reports and its kind, so
 * a redelivered event stores one notification. No exception text is put in a notice: the history already shows the
 * localized error.
 */
final class ScheduleNotices {

    static final String PAUSED_TYPE = "schedule_paused";
    static final String FAILED_TYPE = "schedule_failed";
    static final String LINK = "/runs/schedules";

    static final String PAUSED_TITLE = "notification.schedule.paused.title";
    static final String FAILED_TITLE = "notification.schedule.failed.title";
    static final String FAILED_BODY = "notification.schedule.failed.body";
    static final String INTERRUPTED_BODY = "notification.schedule.interrupted.body";

    private ScheduleNotices() {
    }

    /** The key of the body for one pause reason. */
    static String pausedBody(PauseReason reason) {
        return "notification.schedule.paused." + reason.wire() + ".body";
    }

    /**
     * A schedule was paused. The workflow name is the first argument except for {@code workflowUnavailable}: the
     * member may no longer be allowed to see it.
     *
     * @param subject what the notice reports, such as a fire id
     */
    static NotificationRequested paused(UUID ownerId, String subject, PauseReason reason, String workflowName) {
        List<Object> args = reason == PauseReason.WORKFLOW_UNAVAILABLE ? List.of() : List.of(workflowName);
        return new NotificationRequested(id(subject, "paused"), ownerId, PAUSED_TYPE, PAUSED_TITLE,
                pausedBody(reason), args, LINK);
    }

    /** A scheduled run did not start and the schedule stays. */
    static NotificationRequested failed(UUID ownerId, UUID fireId, String workflowName) {
        return new NotificationRequested(id(fireId.toString(), "failed"), ownerId, FAILED_TYPE, FAILED_TITLE,
                FAILED_BODY, List.of(workflowName), LINK);
    }

    /** A fire stuck {@code starting} was failed as interrupted. */
    static NotificationRequested interrupted(UUID ownerId, UUID fireId, String workflowName) {
        return new NotificationRequested(id(fireId.toString(), "interrupted"), ownerId, FAILED_TYPE, FAILED_TITLE,
                INTERRUPTED_BODY, List.of(workflowName), LINK);
    }

    static UUID id(String subject, String kind) {
        return UUID.nameUUIDFromBytes(("schedule-fire:" + subject + ":" + kind).getBytes(StandardCharsets.UTF_8));
    }
}
