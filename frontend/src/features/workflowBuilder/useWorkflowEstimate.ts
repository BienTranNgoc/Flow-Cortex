import { useQuery } from '@tanstack/react-query';
import type { WorkflowEstimate } from '@flow-cortex/api-client';
import { builderGetWorkflowEstimate } from './builderApi';
import { builderKeys } from './builderKeys';

/**
 * What the estimate read says now: still unread, credits switched off (no price is shown anywhere),
 * a failed read (the step line shows a dash and nothing else is blocked), or the estimate itself.
 */
export type EstimateRead =
  | { readonly kind: 'loading' }
  | { readonly kind: 'off' }
  | { readonly kind: 'error' }
  | { readonly kind: 'ready'; readonly estimate: WorkflowEstimate };

/**
 * The live draft's estimate. It sits under `['workflows', id]`, so each write's invalidation reads it
 * once more and a pin change moves the numbers without a reload; it is never polled.
 */
export function useWorkflowEstimate(workflowId: string): EstimateRead {
  const query = useQuery({
    queryKey: builderKeys.estimate(workflowId),
    queryFn: () => builderGetWorkflowEstimate(workflowId),
    refetchInterval: false,
    enabled: workflowId !== '',
  });
  if (query.data) return { kind: 'ready', estimate: query.data };
  if (query.data === null) return { kind: 'off' };
  if (query.isError) return { kind: 'error' };
  return { kind: 'loading' };
}
