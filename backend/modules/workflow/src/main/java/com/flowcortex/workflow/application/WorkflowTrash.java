package com.flowcortex.workflow.application;

import com.flowcortex.trash.api.TrashBin;
import com.flowcortex.trash.api.TrashRecord;
import com.flowcortex.workflow.application.ScheduleRefusals.PauseReason;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.infrastructure.WorkflowTrashStore;
import com.flowcortex.workflow.infrastructure.WorkflowTrashStore.PausedSchedule;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** What a workflow's soft delete does beyond the mark on its row; runs inside the delete's transaction. */
@Component
class WorkflowTrash {

    static final String TYPE = "workflow";
    static final String LOCATION_CODE = "trash.location.workflows";

    private final WorkflowTrashStore store;
    private final TrashBin trash;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    WorkflowTrash(WorkflowTrashStore store, TrashBin trash, ApplicationEventPublisher events, Clock clock) {
        this.store = store;
        this.trash = trash;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Stops every schedule of the workflow and puts it in its owner's Trash. A delete by staff is not recorded: the
     * owner could otherwise undo it.
     */
    void deleted(Workflow workflow, UUID deletedBy) {
        Instant now = clock.instant();
        for (PausedSchedule schedule : store.pauseSchedules(workflow.getId(), PauseReason.WORKFLOW_UNAVAILABLE.wire(),
                now)) {
            if (!schedule.ownerId().equals(deletedBy)) {
                events.publishEvent(ScheduleNotices.paused(schedule.ownerId(),
                        "deleted:" + schedule.id() + ":" + now.toEpochMilli(), PauseReason.WORKFLOW_UNAVAILABLE, ""));
            }
        }
        if (workflow.getOwnerId().equals(deletedBy)) {
            trash.record(new TrashRecord(TYPE, workflow.getId().toString(), workflow.getOwnerId(), deletedBy,
                    workflow.getName(), LOCATION_CODE));
        }
    }
}
