import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ApiError,
  authHeaders,
  deleteWorkflowData,
  getWorkflowData,
  listWorkflowData,
  putWorkflowData,
  unwrap,
  type PutDataEntryRequest,
} from '@flow-cortex/api-client';
import { builderKeys } from '../../workflowBuilder/builderKeys';

/** Every entry of the workflow without its value, newest update first; the API returns them all at once. */
export function useDataStore(workflowId: string, enabled = true) {
  return useQuery({
    queryKey: builderKeys.dataStore(workflowId),
    queryFn: () => unwrap(listWorkflowData(workflowId, authHeaders())),
    enabled,
  });
}

export const readEntry = (workflowId: string, key: string) =>
  unwrap(getWorkflowData(workflowId, key, authHeaders()));

/** One entry for the editor, read afresh each time and never replaced while it is being edited. */
export function useEntry(workflowId: string, key: string) {
  return useQuery({
    queryKey: ['workflow-data-entry', workflowId, key],
    queryFn: () => readEntry(workflowId, key),
    staleTime: Infinity,
    gcTime: 0,
  });
}

/** The entry is no longer the one the member opened. */
export const isConflict = (error: unknown): boolean =>
  error instanceof ApiError && error.problem?.code === 'DATA_STORE_CONFLICT';

function useRefresh(workflowId: string) {
  const queryClient = useQueryClient();
  return () => {
    void queryClient.invalidateQueries({ queryKey: builderKeys.dataStore(workflowId) });
    void queryClient.invalidateQueries({ queryKey: builderKeys.readiness(workflowId) });
  };
}

export function useSaveEntry(workflowId: string) {
  return useMutation({
    mutationFn: ({ key, body }: { key: string; body: PutDataEntryRequest }) =>
      unwrap(putWorkflowData(workflowId, key, body, authHeaders())),
    // A refusal may mean the list on screen is old.
    onSettled: useRefresh(workflowId),
  });
}

export function useDeleteEntry(workflowId: string) {
  return useMutation({
    mutationFn: ({ key, updatedAt }: { key: string; updatedAt: string | undefined }) =>
      unwrap(
        deleteWorkflowData(
          workflowId,
          key,
          updatedAt === undefined ? undefined : { expectedUpdatedAt: updatedAt },
          authHeaders(),
        ),
      ),
    onSettled: useRefresh(workflowId),
  });
}
