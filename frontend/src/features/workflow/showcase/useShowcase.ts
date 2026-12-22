import { useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ApiError,
  authHeaders,
  getWorkflowShowcase,
  listWorkflowShowcases,
  pinWorkflowSample,
  previewWorkflowSample,
  removeWorkflowCover,
  setWorkflowCover,
  unpinWorkflowSample,
  unwrap,
  type ShowcaseResponse,
} from '@flow-cortex/api-client';

const SHOWCASES_KEY = ['showcases'] as const;
/** The server takes at most this many ids a call. */
const IDS_PER_CALL = 50;
/** The links in a showcase live 15 minutes. */
const FRESH_MS = 10 * 60_000;

/** Covers and samples of the workflows on a page of cards, by id; empty while they load or when the read fails. */
export function useShowcases(
  ids: readonly (string | undefined)[],
): ReadonlyMap<string, ShowcaseResponse> {
  const known = [...new Set(ids.filter((id): id is string => id !== undefined))];
  const chunks: string[][] = [];
  for (let at = 0; at < known.length; at += IDS_PER_CALL) {
    chunks.push(known.slice(at, at + IDS_PER_CALL));
  }
  return useQueries({
    queries: chunks.map((chunk) => ({
      queryKey: [...SHOWCASES_KEY, 'list', chunk],
      queryFn: () => unwrap(listWorkflowShowcases({ ids: chunk }, authHeaders())),
      staleTime: FRESH_MS,
    })),
    combine: (results) =>
      new Map(
        results.flatMap((result) => result.data ?? []).map((item) => [item.workflowId, item]),
      ),
  });
}

export function useShowcase(workflowId: string, enabled = true) {
  return useQuery({
    queryKey: [...SHOWCASES_KEY, 'item', workflowId],
    queryFn: () => unwrap(getWorkflowShowcase(workflowId, authHeaders())),
    staleTime: FRESH_MS,
    enabled,
  });
}

export type ShowcaseChange =
  | { readonly kind: 'cover'; readonly assetId: string | null }
  | { readonly kind: 'pin'; readonly runId: string; readonly contentHash: string }
  | { readonly kind: 'unpin' };

function send(workflowId: string, change: ShowcaseChange) {
  if (change.kind === 'cover') {
    return change.assetId === null
      ? unwrap(removeWorkflowCover(workflowId, authHeaders()))
      : unwrap(setWorkflowCover(workflowId, { assetId: change.assetId }, authHeaders()));
  }
  if (change.kind === 'unpin') return unwrap(unpinWorkflowSample(workflowId, authHeaders()));
  const { runId, contentHash } = change;
  return unwrap(pinWorkflowSample(workflowId, { runId, contentHash }, authHeaders()));
}

const previewKey = (workflowId: string, runId: string) =>
  ['showcase-preview', workflowId, runId] as const;

/** What others would see of this run. Read afresh each time it is shown, and never replaced while the owner reads it. */
export function useSamplePreview(workflowId: string, runId: string) {
  return useQuery({
    queryKey: previewKey(workflowId, runId),
    queryFn: () => unwrap(previewWorkflowSample(workflowId, { runId }, authHeaders())),
    staleTime: Infinity,
    gcTime: 0,
  });
}

/** The owner's change to the cover or the sample; the answer is the new showcase. */
export function useChangeShowcase(workflowId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (change: ShowcaseChange) => send(workflowId, change),
    onSuccess: (showcase) => {
      queryClient.setQueryData([...SHOWCASES_KEY, 'item', workflowId], showcase);
      void queryClient.invalidateQueries({ queryKey: [...SHOWCASES_KEY, 'list'] });
    },
    onError: (error, change) => {
      // The result is no longer the one that was confirmed: show the owner the current one.
      if (change.kind === 'pin' && error instanceof ApiError && error.status === 409) {
        void queryClient.invalidateQueries({ queryKey: previewKey(workflowId, change.runId) });
      }
    },
  });
}
