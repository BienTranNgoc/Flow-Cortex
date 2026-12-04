import { useQuery } from '@tanstack/react-query';
import type { WorkflowVersionDiffResponse } from '@flow-cortex/api-client';
import { builderGetDraftDiff } from './builderApi';
import { builderKeys } from './builderKeys';

/**
 * The draft against the version members run. It sits under `['workflows', id]`, so each write's
 * invalidation refetches it once; it is never polled.
 */
export function useDraftDiff(workflowId: string, enabled: boolean) {
  return useQuery({
    queryKey: builderKeys.diff(workflowId),
    queryFn: () => builderGetDraftDiff(workflowId),
    enabled,
    refetchInterval: false,
  });
}

/** Changed steps (added, removed, modified or moved), plus one for a new name. */
export function draftChangeCount(diff: WorkflowVersionDiffResponse): number {
  return diff.steps.length + (diff.name.changed ? 1 : 0);
}
