import { ApiError, authHeaders, openTopupOrder, unwrap } from '@flow-cortex/api-client';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { problemDetailOf } from '../../lib/problemMessage';
import { TOPUPS_PATH, withReturn } from './topups';

export interface OpenOrderConflict {
  readonly packageId: string;
  readonly orderId: string;
  readonly description: string;
  readonly amount: number;
  readonly expiresAt: string;
}

export type OpenFailure = { readonly kind: 'off' } | { readonly kind: 'error'; detail?: string };

function conflictOf(error: unknown, packageId: string): OpenOrderConflict | undefined {
  if (!(error instanceof ApiError) || error.status !== 409) return undefined;
  const problem = error.problem as unknown as Partial<OpenOrderConflict> & { code?: string };
  if (problem?.code !== 'open_order_exists') return undefined;
  return { ...(problem as OpenOrderConflict), packageId };
}

/** Opens an order for a package; another open one is put to the member first. */
export function useOpenTopup(returnTo: string | null) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [conflict, setConflict] = useState<OpenOrderConflict | null>(null);
  const [failure, setFailure] = useState<OpenFailure | null>(null);
  const show = (orderId: string) =>
    navigate(withReturn(`${TOPUPS_PATH}/${orderId}`, returnTo));

  const mutation = useMutation({
    mutationFn: (request: { packageId: string; replaceOrderId?: string }) =>
      unwrap(openTopupOrder(request, authHeaders())),
    onMutate: () => setFailure(null),
    onSuccess: (order) => {
      setConflict(null);
      void queryClient.invalidateQueries({ queryKey: ['billing', 'transactions'] });
      show(order.id);
    },
    onError: (error, request) => {
      const open = conflictOf(error, request.packageId);
      setConflict(open ?? null);
      if (open) return;
      const status = error instanceof ApiError ? error.status : undefined;
      // Only a refusal carries words meant for the member; a 500 does not.
      const detail = status === 403 || status === 404 ? problemDetailOf(error) : undefined;
      setFailure(status === 503 ? { kind: 'off' } : { kind: 'error', ...(detail && { detail }) });
    },
  });

  return {
    busyPackageId: mutation.isPending ? mutation.variables?.packageId : undefined,
    failure,
    conflict,
    open: (packageId: string) => {
      if (!mutation.isPending) mutation.mutate({ packageId });
    },
    close: () => setConflict(null),
    continueOpen: () => conflict && show(conflict.orderId),
    replace: () => {
      if (!conflict || mutation.isPending) return;
      setConflict(null);
      mutation.mutate({ packageId: conflict.packageId, replaceOrderId: conflict.orderId });
    },
  };
}
