import {
  ApiError,
  authHeaders,
  openPlanOrder,
  openTopupOrder,
  unwrap,
} from '@flow-cortex/api-client';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { problemDetailOf } from '../../lib/problemMessage';
import { RUNNING_PLAN_KEY } from './plans';
import { TOPUPS_PATH, withReturn } from './topups';

/** What an order buys. */
export type OrderItem =
  { readonly packageId: string } | { readonly planId: string; readonly forNextPeriod?: boolean };

/** `busyId` while an order for the next period is being opened: the same plan can also be an upgrade. */
export const nextPeriodBusyId = (planId: string) => `${planId}:next`;

function busyIdOf(item: OrderItem): string {
  if ('packageId' in item) return item.packageId;
  return item.forNextPeriod ? nextPeriodBusyId(item.planId) : item.planId;
}

export interface OpenOrderConflict {
  readonly item: OrderItem;
  readonly orderId: string;
  readonly description: string;
  readonly amount: number;
  readonly expiresAt: string;
}

export type OpenFailure = { readonly kind: 'off' } | { readonly kind: 'error'; detail?: string };

function conflictOf(error: unknown, item: OrderItem): OpenOrderConflict | undefined {
  if (!(error instanceof ApiError) || error.status !== 409) return undefined;
  const problem = error.problem as unknown as Partial<OpenOrderConflict> & { code?: string };
  if (problem?.code !== 'open_order_exists') return undefined;
  return { ...(problem as OpenOrderConflict), item };
}

/** Opens an order for a package or a plan; another open one is put to the member first. */
export function useOpenTopup(returnTo: string | null) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [conflict, setConflict] = useState<OpenOrderConflict | null>(null);
  const [failure, setFailure] = useState<OpenFailure | null>(null);
  const show = (orderId: string) => navigate(withReturn(`${TOPUPS_PATH}/${orderId}`, returnTo));

  const mutation = useMutation({
    mutationFn: async ({ item, replaceOrderId }: { item: OrderItem; replaceOrderId?: string }) => {
      const replace = replaceOrderId ? { replaceOrderId } : {};
      return 'planId' in item
        ? await unwrap(
            openPlanOrder(
              {
                planId: item.planId,
                ...(item.forNextPeriod && { forNextPeriod: true }),
                ...replace,
              },
              authHeaders(),
            ),
          )
        : await unwrap(openTopupOrder({ packageId: item.packageId, ...replace }, authHeaders()));
    },
    onMutate: () => setFailure(null),
    onSuccess: (order) => {
      setConflict(null);
      void queryClient.invalidateQueries({ queryKey: ['billing', 'transactions'] });
      show(order.id);
    },
    onError: (error, request) => {
      const open = conflictOf(error, request.item);
      setConflict(open ?? null);
      if (open) return;
      const status = error instanceof ApiError ? error.status : undefined;
      // A refusal about the running plan means the one on screen is out of date.
      if (status === 409) void queryClient.invalidateQueries({ queryKey: RUNNING_PLAN_KEY });
      // Only a refusal carries words meant for the member; a 500 does not.
      const detail =
        status === 403 || status === 404 || status === 409 ? problemDetailOf(error) : undefined;
      setFailure(status === 503 ? { kind: 'off' } : { kind: 'error', ...(detail && { detail }) });
    },
  });

  const busy = mutation.isPending ? mutation.variables?.item : undefined;
  const start = (item: OrderItem, replaceOrderId?: string) => {
    if (!mutation.isPending) mutation.mutate({ item, ...(replaceOrderId && { replaceOrderId }) });
  };

  return {
    busyId: busy && busyIdOf(busy),
    failure,
    conflict,
    open: (packageId: string) => start({ packageId }),
    openPlan: (planId: string, forNextPeriod = false) => start({ planId, forNextPeriod }),
    close: () => setConflict(null),
    continueOpen: () => conflict && show(conflict.orderId),
    replace: () => {
      if (!conflict || mutation.isPending) return;
      setConflict(null);
      start(conflict.item, conflict.orderId);
    },
  };
}
