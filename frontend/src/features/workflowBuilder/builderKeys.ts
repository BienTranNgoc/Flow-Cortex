import type { QueryClient } from '@tanstack/react-query';

export const builderKeys = {
  list: () => ['workflows'] as const,
  workflow: (id: string) => ['workflows', id] as const,
  graph: (id: string) => ['workflows', id, 'graph'] as const,
  readiness: (id: string) => ['workflows', id, 'readiness'] as const,
  estimate: (id: string) => ['workflows', id, 'estimate'] as const,
  diff: (id: string) => ['workflows', id, 'diff'] as const,
  dataStore: (id: string) => ['workflows', id, 'data'] as const,
};

/**
 * Marks the workflow and the list stale after a write; the list cache is never patched by hand,
 * so the server stays the only source of what the list shows. The list prefix also covers the
 * workflow's own queries, so its call must not cancel a refetch the first call already started:
 * each active query of the workflow (graph, diff, readiness) is read once per write.
 */
export function invalidateWorkflow(queryClient: QueryClient, id: string): Promise<unknown> {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: builderKeys.workflow(id) }),
    queryClient.invalidateQueries({ queryKey: builderKeys.list() }, { cancelRefetch: false }),
  ]);
}
