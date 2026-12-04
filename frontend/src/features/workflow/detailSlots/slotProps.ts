import type { WorkflowResponse } from '@flow-cortex/api-client';

/** What WorkflowDetailPage hands to each of its mount points. */
export interface WorkflowSlotProps {
  readonly workflow: WorkflowResponse;
  /** Whether the page treats this as the Product Video workflow (same rule as its start form). */
  readonly productVideo: boolean;
}
