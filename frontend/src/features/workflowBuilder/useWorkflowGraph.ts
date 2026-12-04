import { useQuery } from '@tanstack/react-query';
import { builderGetGraph } from './builderApi';
import { builderKeys } from './builderKeys';

/**
 * The server's structure of the workflow: the only source of edges and problems. Every write
 * invalidates `['workflows', id]`, which covers this key, so an active canvas refetches after each one.
 */
export function useWorkflowGraph(workflowId: string, enabled = true) {
  return useQuery({
    queryKey: builderKeys.graph(workflowId),
    queryFn: () => builderGetGraph(workflowId),
    enabled,
  });
}
