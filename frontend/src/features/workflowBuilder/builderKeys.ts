import type { QueryClient } from '@tanstack/react-query';

export const builderKeys = {
  list: () => ['workflows'] as const,
  workflow: (id: string) => ['workflows', id] as const,
  graph: (id: string) => ['workflows', id, 'graph'] as const,
  readiness: (id: string) => ['workflows', id, 'readiness'] as const,
  diff: (id: string) => ['workflows', id, 'diff'] as const,
};

/**
 * Marks the workflow and the list stale after a write; the list cache is never patched by hand,
 * so the server stays the only source of what the list shows.
 */
export function invalidateWorkflow(queryClient: QueryClient, id: string): Promise<unknown> {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: builderKeys.workflow(id) }),
    queryClient.invalidateQueries({ queryKey: builderKeys.list() }),
  ]);
}
