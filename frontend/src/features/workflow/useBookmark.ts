import { useRef } from 'react';
import { useMutation, useQueryClient, type QueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { ApiError, authHeaders, forkWorkflow, unwrap } from '@flow-cortex/api-client';
import type { WorkflowResponse } from '@flow-cortex/api-client';
import { useBookmarkToggle as useMarketplaceBookmark } from '../marketplace/useMarketplace';
import { forkProblem } from './forkProblem';

// The request and the marketplace caches (browse, recommended, similar, counts, saved list) belong
// to PR #153's `useBookmarkToggle`; this hook only adds what the workflow list and page need on top
// of it: the optimistic value, the rollback, the pending guard and the 404 handling.

const LIST_KEY = ['workflows'] as const;

/** Writes `bookmarked` into the list and the detail cache entries; an absent entry stays absent. */
function setBookmarked(client: QueryClient, id: string, bookmarked: boolean) {
  client.setQueryData<WorkflowResponse[]>(LIST_KEY, (list) =>
    list?.map((workflow) => (workflow.id === id ? { ...workflow, bookmarked } : workflow)),
  );
  client.setQueryData<WorkflowResponse>([...LIST_KEY, id], (workflow) =>
    workflow ? { ...workflow, bookmarked } : workflow,
  );
}

/**
 * Save or unsave one workflow. The caches change at once and change back when the request fails;
 * a 404 removes the workflow from the list instead. A press while a request is pending is ignored.
 * Mutation answers of other routes carry `bookmarked: false`, so success marks the reads stale.
 */
export function useBookmarkToggle(workflowId: string) {
  const client = useQueryClient();
  const busy = useRef(false);
  const marketplace = useMarketplaceBookmark();
  const mutation = useMutation({
    mutationFn: (next: boolean) => marketplace.mutateAsync({ id: workflowId, bookmarked: next }),
    onMutate: async (next) => {
      // An older read still in flight would land on top of the optimistic value.
      // Only the list and this detail: the bare prefix would also cancel versions and schedule reads.
      await Promise.all([
        client.cancelQueries({ queryKey: [...LIST_KEY], exact: true }),
        client.cancelQueries({ queryKey: [...LIST_KEY, workflowId], exact: true }),
      ]);
      setBookmarked(client, workflowId, next);
    },
    onError: (error, next) => {
      if (error instanceof ApiError && error.status === 404) {
        client.setQueryData<WorkflowResponse[]>(LIST_KEY, (list) =>
          list?.filter((workflow) => workflow.id !== workflowId),
        );
        client.removeQueries({ queryKey: [...LIST_KEY, workflowId], exact: true });
        return;
      }
      setBookmarked(client, workflowId, !next);
    },
    onSuccess: () => client.invalidateQueries({ queryKey: [...LIST_KEY] }),
    onSettled: () => {
      busy.current = false;
    },
  });

  /** `current` is what the member sees now; the request carries the opposite. */
  function toggle(current: boolean) {
    if (busy.current) return;
    busy.current = true;
    mutation.mutate(!current);
  }

  return {
    toggle,
    isPending: mutation.isPending,
    pendingValue: mutation.variables,
    error: mutation.error,
  };
}

/** Copies a workflow the member can see into their drafts and opens the new draft. */
export function useForkWorkflow(workflowId: string) {
  const client = useQueryClient();
  const navigate = useNavigate();
  return useMutation({
    mutationFn: () => unwrap(forkWorkflow(workflowId, authHeaders())),
    onSuccess: (created) => {
      void client.invalidateQueries({ queryKey: [...LIST_KEY] });
      navigate(`/workflows/${created.id}`);
    },
    onError: (error) => {
      if (forkProblem(error).effect === 'refetch') {
        void client.invalidateQueries({ queryKey: [...LIST_KEY, workflowId], exact: true });
      }
    },
  });
}
