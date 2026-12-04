import type { WorkflowSlotProps } from './slotProps';

/**
 * Mount point right after the start form (and the similar workflows) on the workflow detail
 * page. Owners fill it in this fixed order: SchedulePanel, BatchSlot, VersionsPanel (member-ui).
 */
export function WorkflowAfterStart(_props: Readonly<WorkflowSlotProps>) {
  return null;
}
