import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ApiError,
  authHeaders,
  getWorkflow,
  getWorkflowAccessLog,
  getWorkflowByShareKey,
  getWorkflowSharing,
  listWorkflowLinkGrants,
  regenerateWorkflowShareKey,
  revokeAllWorkflowLinkGrants,
  revokeWorkflowLinkGrant,
  unwrap,
} from '@flow-cortex/api-client';

const PAGE_SIZE = 20;

// Under the workflow's own key, so a visibility change reloads these too.
const sharingKey = (id: string) => ['workflows', id, 'sharing'] as const;
const grantsKey = (id: string) => ['workflows', id, 'link-grants'] as const;
const accessLogKey = (id: string) => ['workflows', id, 'access-log'] as const;

interface CursorPage {
  readonly meta?: { readonly nextCursor?: string | null } | undefined;
}

const nextCursor = (page: CursorPage) => page.meta?.nextCursor ?? undefined;

const pageParams = (cursor: string | null) => ({
  limit: PAGE_SIZE,
  ...(cursor === null ? {} : { cursor }),
});

export function useSharingSettings(workflowId: string) {
  return useQuery({
    queryKey: sharingKey(workflowId),
    queryFn: () => unwrap(getWorkflowSharing(workflowId, authHeaders())),
  });
}

/** Replaces the key: the old link stops at once, and people who already got in keep their access. */
export function useReplaceLink(workflowId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: () => unwrap(regenerateWorkflowShareKey(workflowId, authHeaders())),
    onSuccess: (settings) => queryClient.setQueryData(sharingKey(workflowId), settings),
    onError: () => queryClient.invalidateQueries({ queryKey: sharingKey(workflowId) }),
  });
}

export function useLinkGrants(workflowId: string) {
  return useInfiniteQuery({
    queryKey: grantsKey(workflowId),
    queryFn: ({ pageParam }) =>
      unwrap(listWorkflowLinkGrants(workflowId, pageParams(pageParam), authHeaders())),
    initialPageParam: null as string | null,
    getNextPageParam: nextCursor,
  });
}

/** Removes one person, or everyone when no user is named. */
export function useRevokeGrant(workflowId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (userId: string | null) =>
      unwrap(
        userId === null
          ? revokeAllWorkflowLinkGrants(workflowId, authHeaders())
          : revokeWorkflowLinkGrant(workflowId, userId, authHeaders()),
      ),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: grantsKey(workflowId) }),
  });
}

export function useAccessLog(workflowId: string, enabled: boolean) {
  return useInfiniteQuery({
    queryKey: accessLogKey(workflowId),
    queryFn: ({ pageParam }) =>
      unwrap(getWorkflowAccessLog(workflowId, pageParams(pageParam), authHeaders())),
    initialPageParam: null as string | null,
    getNextPageParam: nextCursor,
    enabled,
  });
}

/** A dead or refused link answers the same again, so only network and server failures retry. */
const retryLink = (failures: number, error: unknown) =>
  !(error instanceof ApiError && error.status < 500) && failures < 2;

/** What the link shows; it needs no sign-in, and names the reader in the log when there is one. */
export function useSharedWorkflow(key: string, enabled: boolean) {
  return useQuery({
    queryKey: ['shared-workflow', key],
    queryFn: () => unwrap(getWorkflowByShareKey(encodeURIComponent(key), authHeaders())),
    enabled,
    retry: retryLink,
    // Every read is written to the owner's access log, so a return to the tab must not add one.
    refetchOnWindowFocus: false,
  });
}

/** Presents the key as a signed-in member, which is what grants lasting access to the workflow. */
export function useEnterSharedWorkflow(key: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (workflowId: string) => unwrap(getWorkflow(workflowId, { key }, authHeaders())),
    onSuccess: (workflow, workflowId) => {
      queryClient.setQueryData(['workflows', workflowId], workflow);
    },
  });
}

export const shareUrl = (key: string) =>
  `${window.location.origin}/w/${encodeURIComponent(key)}`;
