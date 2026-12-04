import { useMutation, useQueryClient } from '@tanstack/react-query';
import { authHeaders, setWorkflowVisibility, unwrap } from '@flow-cortex/api-client';
import type { SetVisibilityRequest } from '@flow-cortex/api-client';
import { invalidateWorkflow } from './builderKeys';

export interface VisibilityState {
  visibility: SetVisibilityRequest['visibility'];
  /** ISO instant; only meaningful for `unlisted`. */
  expiresAt?: string | null | undefined;
}

const instant = (value: string | null | undefined) => (value ? new Date(value).getTime() : null);

/** Only the changed choice, or `null` when the owner confirmed what is already stored. */
export function visibilityBody(
  stored: VisibilityState,
  next: VisibilityState,
): SetVisibilityRequest | null {
  const unlisted = next.visibility === 'unlisted';
  const sameExpiry = instant(stored.expiresAt) === instant(next.expiresAt);
  if (next.visibility === stored.visibility && (!unlisted || sameExpiry)) return null;
  return unlisted
    ? { visibility: next.visibility, expiresAt: next.expiresAt ?? null }
    : { visibility: next.visibility };
}

export function useWorkflowVisibility(id: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: SetVisibilityRequest) =>
      unwrap(setWorkflowVisibility(id, body, authHeaders())),
    onSuccess: () => invalidateWorkflow(queryClient, id),
  });
}
