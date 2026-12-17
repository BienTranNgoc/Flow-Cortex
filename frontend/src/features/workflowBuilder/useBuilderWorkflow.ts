import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiError, authHeaders, getWorkflow, unwrap } from '@flow-cortex/api-client';
import type { UpdateWorkflowRequest } from '@flow-cortex/api-client';
import { builderCreateWorkflow, builderDeleteWorkflow, builderUpdateWorkflow } from './builderApi';
import { builderKeys, invalidateWorkflow } from './builderKeys';

/** The workflow with its served steps, under the same key the detail page reads. */
export function useBuilderWorkflow(id: string) {
  return useQuery({
    queryKey: builderKeys.workflow(id),
    queryFn: () => unwrap(getWorkflow(id, undefined, authHeaders())),
    enabled: Boolean(id),
  });
}

/**
 * Refetches the workflow and every sub-resource that already exists under it (graph, readiness,
 * diff share the `['workflows', id]` prefix). Field text lives in the panels, so it is untouched.
 */
export function useReloadBuilder(id: string) {
  const queryClient = useQueryClient();
  return () => queryClient.invalidateQueries({ queryKey: builderKeys.workflow(id) });
}

export function useCreateWorkflow() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (name: string) => builderCreateWorkflow({ name }),
    onSuccess: (created) => (created.id ? invalidateWorkflow(queryClient, created.id) : undefined),
  });
}

/** A write queue of the page (`useBuilderSteps().enqueue`) keeps a rename behind the step writes in flight. */
export type WriteQueue = <T>(job: () => Promise<T>) => Promise<T>;

export function useRenameWorkflow(id: string, enqueue?: WriteQueue) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: UpdateWorkflowRequest) =>
      enqueue ? enqueue(() => builderUpdateWorkflow(id, body)) : builderUpdateWorkflow(id, body),
    onSuccess: () => invalidateWorkflow(queryClient, id),
  });
}

/** A 404 counts as done: the workflow is already gone, which is what the owner asked for. */
export function useDeleteWorkflow(id: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async () => {
      try {
        await builderDeleteWorkflow(id);
      } catch (error) {
        if (!(error instanceof ApiError && error.status === 404)) throw error;
      }
    },
    onSuccess: () => {
      // Invalidating the workflow itself would refetch a row that no longer exists.
      queryClient.removeQueries({ queryKey: builderKeys.workflow(id) });
      return queryClient.invalidateQueries({ queryKey: builderKeys.list() });
    },
  });
}
