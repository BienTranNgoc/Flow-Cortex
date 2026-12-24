import { BatchSlot } from '../../batches/BatchSlot';
import { SchedulePanel } from '../../schedules/SchedulePanel';
import { DataStorePanel } from '../dataStore/DataStorePanel';
import { WorkflowReviews } from '../reviews/WorkflowReviews';
import { WorkflowShowcase } from '../showcase/WorkflowShowcase';
import { VersionsPanel } from '../versions/VersionsPanel';
import type { WorkflowSlotProps } from './slotProps';

/**
 * Mount point right after the start form (and the similar workflows) on the workflow detail
 * page, in this fixed order: WorkflowShowcase (cover and sample), SchedulePanel, BatchSlot, DataStorePanel (owner),
 * VersionsPanel (member-ui), WorkflowReviews.
 * Each panel decides for itself whether it shows (start input, feature flag, Ad Video, visibility).
 */
export function WorkflowAfterStart({
  workflow,
  adVideo,
  showReviews = true,
}: Readonly<WorkflowSlotProps & { showReviews?: boolean }>) {
  return (
    <>
      <WorkflowShowcase workflow={workflow} adVideo={adVideo} />
      <SchedulePanel workflow={workflow} adVideo={adVideo} />
      <BatchSlot workflow={workflow} adVideo={adVideo} />
      <DataStorePanel workflow={workflow} adVideo={adVideo} />
      <VersionsPanel workflow={workflow} adVideo={adVideo} />
      {showReviews && <WorkflowReviews workflow={workflow} />}
    </>
  );
}
