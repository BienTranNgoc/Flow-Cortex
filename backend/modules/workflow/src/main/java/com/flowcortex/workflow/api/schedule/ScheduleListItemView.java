package com.flowcortex.workflow.api.schedule;

/** One row of the caller's schedule list: the schedule and the name of its workflow. */
public record ScheduleListItemView(ScheduleView schedule, String workflowName) {
}
