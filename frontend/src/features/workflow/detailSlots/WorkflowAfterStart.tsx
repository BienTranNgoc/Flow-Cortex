import { BatchSlot } from '../../batches/BatchSlot';
import { SchedulePanel } from '../../schedules/SchedulePanel';
import { VersionsPanel } from '../versions/VersionsPanel';
import type { WorkflowSlotProps } from './slotProps';

/**
 * Mount point right after the start form (and the similar workflows) on the workflow detail
 * page, in this fixed order: SchedulePanel, BatchSlot, VersionsPanel (member-ui). Each panel
 * decides for itself whether it shows (start input, feature flag, Product Video).
 */
export function WorkflowAfterStart({ workflow, productVideo }: Readonly<WorkflowSlotProps>) {
  return (
    <>
      <SchedulePanel workflow={workflow} productVideo={productVideo} />
      <BatchSlot workflow={workflow} productVideo={productVideo} />
      <VersionsPanel workflow={workflow} productVideo={productVideo} />
    </>
  );
}
