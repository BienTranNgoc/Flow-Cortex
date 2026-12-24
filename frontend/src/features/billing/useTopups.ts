import {
  ApiError,
  authHeaders,
  getTopupCredit,
  getTopupOrder,
  listTopupPackages,
  unwrap,
  type TopupOrderResponse,
} from '@flow-cortex/api-client';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useFeatures } from '../../app/useFeatures';
import { invalidateBalance } from '../credits/useBalance';
import { RUNNING_PLAN_KEY } from './plans';

const ORDER_POLL_MS = 3_000;
const CREDIT_POLL_MS = 2_000;

export function useTopupsAvailable(): boolean {
  const { credits, simulatedTopups } = useFeatures();
  return credits && simulatedTopups;
}

export function useTopupPackages() {
  return useQuery({
    queryKey: ['billing', 'topup-packages'],
    queryFn: async () => (await unwrap(listTopupPackages())).data,
  });
}

export type TopupLookup =
  | { readonly kind: 'found'; readonly order: TopupOrderResponse; readonly receivedAt: number }
  | { readonly kind: 'notFound' }
  | { readonly kind: 'off' };

export const topupKey = (orderId: string) => ['billing', 'topup', orderId] as const;

export function foundOrder(order: TopupOrderResponse): TopupLookup {
  return { kind: 'found', order, receivedAt: performance.now() };
}

export const NOTICE_WATCH_MS = 60_000;

/**
 * Polled while the order is open and the tab is visible, and until `watchUntil` (a
 * `performance.now()` reading) while a notice still being processed may pay an expired one.
 */
export function useTopupOrder(orderId: string, watchUntil: number) {
  return useQuery({
    queryKey: topupKey(orderId),
    queryFn: async (): Promise<TopupLookup> => {
      try {
        return foundOrder(await unwrap(getTopupOrder(orderId, authHeaders())));
      } catch (error) {
        if (error instanceof ApiError && error.status === 404) return { kind: 'notFound' };
        if (error instanceof ApiError && error.status === 503) return { kind: 'off' };
        throw error;
      }
    },
    refetchInterval: (query) => {
      const data = query.state.data;
      if (data?.kind !== 'found') return false;
      const { status, plan } = data.order;
      const watched = status !== 'succeeded' && performance.now() < watchUntil;
      const planWaiting = status === 'succeeded' && plan?.outcome === 'waiting';
      return status === 'pending' || watched || planWaiting ? ORDER_POLL_MS : false;
    },
    refetchOnWindowFocus: true,
  });
}

export const topupCreditKey = (paymentId: string) =>
  ['billing', 'topup-credit', paymentId] as const;

/** A plan booked for the next period changes what the plan screens show, but not the wallet. */
export function useBookedRefresh(orderId: string, booked: boolean) {
  const queryClient = useQueryClient();
  useEffect(() => {
    if (!booked) return;
    void invalidateBalance(queryClient);
    void queryClient.invalidateQueries({ queryKey: RUNNING_PLAN_KEY });
    void queryClient.invalidateQueries({ queryKey: ['billing', 'transactions'] });
    void queryClient.invalidateQueries({ queryKey: ['billing', 'transaction', orderId] });
    void queryClient.invalidateQueries({ queryKey: ['credits', 'ledger'] });
  }, [booked, orderId, queryClient]);
}

/** The purchase is complete only once the credits are in the wallet. */
export function useTopupCredit(orderId: string, paid: boolean) {
  const queryClient = useQueryClient();
  const query = useQuery({
    queryKey: topupCreditKey(orderId),
    queryFn: () => unwrap(getTopupCredit(orderId, authHeaders())),
    enabled: paid,
    refetchInterval: (state) => (state.state.data?.credited ? false : CREDIT_POLL_MS),
  });
  const credited = paid && query.data?.credited === true;

  useEffect(() => {
    if (!credited) return;
    void invalidateBalance(queryClient);
    void queryClient.invalidateQueries({ queryKey: ['billing', 'transactions'] });
    void queryClient.invalidateQueries({ queryKey: ['billing', 'transaction', orderId] });
    void queryClient.invalidateQueries({ queryKey: RUNNING_PLAN_KEY });
    void queryClient.invalidateQueries({ queryKey: ['credits', 'ledger'] });
  }, [credited, orderId, queryClient]);

  return credited ? query.data : undefined;
}

/** A monotonic reading that moves every second, so the device clock plays no part. */
export function useTick(): number {
  const [now, setNow] = useState(() => performance.now());
  useEffect(() => {
    const timer = window.setInterval(() => setNow(performance.now()), 1000);
    return () => window.clearInterval(timer);
  }, []);
  return now;
}
