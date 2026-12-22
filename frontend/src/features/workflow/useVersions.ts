import {
  useInfiniteQuery,
  useMutation,
  useQuery,
  useQueryClient,
  type QueryClient,
} from '@tanstack/react-query';
import {
  authHeaders,
  diffWorkflowVersions,
  getWorkflowVersion,
  getWorkflowVersionPin,
  hotfixWorkflow,
  listWorkflowVersions,
  pinWorkflowVersion,
  renameWorkflowVersion,
  rollbackWorkflowVersion,
  saveWorkflowVersion,
  setPublishedWorkflowVersion,
  unpinWorkflowVersion,
  unwrap,
} from '@flow-cortex/api-client';

/** Versions per page of the list; the server caps the limit, so the panel never asks for more. */
export const VERSIONS_PAGE_SIZE = 50;

/** Every sub-resource of a workflow lives under `['workflows', id, ...]` (design D-3). */
export const versionKeys = {
  workflow: (id: string) => ['workflows', id] as const,
  list: (id: string) => ['workflows', id, 'versions'] as const,
  one: (id: string, version: number) => ['workflows', id, 'versions', 'one', version] as const,
  diff: (id: string, source: string, target: string) =>
    ['workflows', id, 'versions', 'diff', source, target] as const,
  pin: (id: string) => ['workflows', id, 'pin'] as const,
};

/** A write changed what the workflow serves or lists: mark the workflow and its versions stale. */
function markStale(client: QueryClient, id: string) {
  return Promise.all([
    client.invalidateQueries({ queryKey: versionKeys.workflow(id), exact: true }),
    client.invalidateQueries({ queryKey: versionKeys.list(id) }),
    client.invalidateQueries({ queryKey: versionKeys.pin(id) }),
  ]);
}

/** Versions newest first, a page of 50 at a time, paged by the `beforeVersion` keyset cursor. */
export function useVersionsQuery(workflowId: string, enabled = true) {
  return useInfiniteQuery({
    queryKey: versionKeys.list(workflowId),
    queryFn: ({ pageParam }) =>
      unwrap(
        listWorkflowVersions(
          workflowId,
          pageParam === undefined
            ? { limit: VERSIONS_PAGE_SIZE }
            : { limit: VERSIONS_PAGE_SIZE, beforeVersion: pageParam },
          authHeaders(),
        ),
      ),
    initialPageParam: undefined as number | undefined,
    getNextPageParam: (lastPage) => lastPage.nextBeforeVersion ?? undefined,
    enabled,
  });
}

export function useVersionQuery(workflowId: string, version: number, enabled = true) {
  return useQuery({
    queryKey: versionKeys.one(workflowId, version),
    queryFn: () => unwrap(getWorkflowVersion(workflowId, version, authHeaders())),
    enabled,
  });
}

/** `source` and `target` are `draft`, `published` or a version number as text. */
export function useDiffQuery(workflowId: string, source: string, target: string, enabled = true) {
  return useQuery({
    queryKey: versionKeys.diff(workflowId, source, target),
    queryFn: () => unwrap(diffWorkflowVersions(workflowId, { source, target }, authHeaders())),
    enabled,
  });
}

/** The caller's own pin of this workflow; `pinnedVersion` is null when nothing is pinned. */
export function usePinQuery(workflowId: string, enabled = true) {
  return useQuery({
    queryKey: versionKeys.pin(workflowId),
    queryFn: () => unwrap(getWorkflowVersionPin(workflowId, authHeaders())),
    enabled,
  });
}

/** Resolves with `deduplicated: true` when the draft equals the latest version and nothing was added. */
export function useSaveVersion(workflowId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (changelog: string) =>
      unwrap(saveWorkflowVersion(workflowId, changelog ? { changelog } : {}, authHeaders())),
    onSuccess: () => markStale(client, workflowId),
  });
}

export function useRenameVersion(workflowId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ version, changelog }: { version: number; changelog: string }) =>
      unwrap(renameWorkflowVersion(workflowId, version, { changelog }, authHeaders())),
    onSuccess: () => markStale(client, workflowId),
  });
}

/** Overwrites the live draft steps and name with a version; resolves with `deduplicated` when they already matched. */
export function useRollbackVersion(workflowId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (version: number) =>
      unwrap(rollbackWorkflowVersion(workflowId, version, {}, authHeaders())),
    onSuccess: () => markStale(client, workflowId),
  });
}

export function useHotfix(workflowId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (note: string) =>
      unwrap(hotfixWorkflow(workflowId, note ? { note } : {}, authHeaders())),
    onSuccess: () => markStale(client, workflowId),
  });
}

/** `versionId` is the id of the version row, not its number. */
export function useSetPublishedVersion(workflowId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (versionId: string) =>
      unwrap(setPublishedWorkflowVersion(workflowId, { versionId }, authHeaders())),
    onSuccess: () => markStale(client, workflowId),
  });
}

export function usePinVersion(workflowId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ version, reason }: { version: number; reason: string }) =>
      unwrap(
        pinWorkflowVersion(workflowId, reason ? { version, reason } : { version }, authHeaders()),
      ),
    onSuccess: () => markStale(client, workflowId),
  });
}

export function useUnpinVersion(workflowId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: () => unwrap(unpinWorkflowVersion(workflowId, authHeaders())),
    onSuccess: () => markStale(client, workflowId),
  });
}
