import {
  answerTestPayment,
  ApiError,
  authHeaders,
  getCheckoutOrder,
  listTopupPackages,
  openTopupCheckout,
  unwrap,
  type CheckoutOrderResponse,
  type TestPaymentRequestChoice,
} from '@flow-cortex/api-client';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef } from 'react';
import { newUuidV4 } from '../support/uuid';

const POLL_MS = 2_000;
const ORDER_REF = /^fc_[0-9a-f]{32}$/;

/** The order reference an address names, or empty when it has another shape and must not reach an API path. */
export const orderRefOf = (value: string | null | undefined) =>
  value && ORDER_REF.test(value) ? value : '';

export type OrderLookup =
  | { readonly kind: 'found'; readonly order: CheckoutOrderResponse }
  | { readonly kind: 'notFound' };

export const resultPath = (orderRef: string) =>
  `/billing/return?orderId=${encodeURIComponent(orderRef)}`;

/** Whether the server may still move the order or its credit by itself. */
export function isMoving(order: CheckoutOrderResponse): boolean {
  return (
    order.state === 'WAITING' ||
    ((order.state === 'PAID' || order.state === 'REFUNDED') && !order.credited)
  );
}

export function useTopupPackages(enabled: boolean) {
  return useQuery({
    queryKey: ['billing', 'topup-packages'],
    queryFn: () => unwrap(listTopupPackages()),
    enabled,
  });
}

/**
 * Opens the order of a package. The key is kept while no answer came back, so the retry gets the order that may
 * already be open. Any answer ends the attempt: after a refusal the same key would only return the closed order,
 * and an order that still waits is continued by the server whatever the key.
 */
export function useOpenTopup() {
  const keys = useRef(new Map<string, string>());
  return useMutation({
    mutationFn: (packageId: string) => {
      const idempotencyKey = keys.current.get(packageId) ?? newUuidV4();
      keys.current.set(packageId, idempotencyKey);
      return unwrap(openTopupCheckout({ packageId, idempotencyKey }, authHeaders()));
    },
    onSettled: (_order, error, packageId) => {
      if (error === null || error instanceof ApiError) keys.current.delete(packageId);
    },
  });
}

/**
 * One order as the server sees it, re-read until it stops moving. A 404 is an answer, so it resolves to
 * `notFound`. Once the order has stopped, the balance, the ledger and the payment history are stale.
 */
export function useCheckoutOrder(orderRef: string) {
  const queryClient = useQueryClient();
  const query = useQuery({
    queryKey: ['billing', 'checkout-order', orderRef],
    queryFn: async (): Promise<OrderLookup> => {
      try {
        return { kind: 'found', order: await unwrap(getCheckoutOrder(orderRef, authHeaders())) };
      } catch (error) {
        if (error instanceof ApiError && error.status === 404) return { kind: 'notFound' };
        throw error;
      }
    },
    enabled: orderRef !== '',
    refetchInterval: ({ state }) =>
      state.data?.kind === 'found' && isMoving(state.data.order) ? POLL_MS : false,
  });

  const stopped = query.data?.kind === 'found' && !isMoving(query.data.order);
  useEffect(() => {
    if (!stopped) return;
    void queryClient.invalidateQueries({ queryKey: ['credits'] });
    void queryClient.invalidateQueries({ queryKey: ['billing', 'transactions'] });
  }, [stopped, queryClient]);

  return query;
}

export function useAnswerTestPayment(orderRef: string) {
  return useMutation({
    mutationFn: (choice: TestPaymentRequestChoice) =>
      unwrap(answerTestPayment(orderRef, { choice }, authHeaders())),
  });
}

/** The order was answered or ran out before this answer reached the server. */
export function isOrderClosed(error: unknown): boolean {
  return error instanceof ApiError && error.status === 409;
}
