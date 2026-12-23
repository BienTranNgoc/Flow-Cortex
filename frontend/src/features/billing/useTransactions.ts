import {
  ApiError,
  authHeaders,
  getBillingTransaction,
  getPurchaseAgreement,
  listBillingTransactions,
  unwrap,
  type TransactionDetailResponse,
} from '@flow-cortex/api-client';
import { keepPreviousData, useQuery } from '@tanstack/react-query';

export const TRANSACTIONS_PAGE_SIZE = 20;

export type TransactionLookup =
  | { readonly kind: 'found'; readonly transaction: TransactionDetailResponse }
  | { readonly kind: 'notFound' };

/** `page` counts from 0, as the API does; `settled` keeps only payments where money reached us. */
export function useTransactionList(page: number, settled: boolean) {
  return useQuery({
    queryKey: ['billing', 'transactions', { page, settled }],
    queryFn: () =>
      unwrap(
        listBillingTransactions(
          { page, size: TRANSACTIONS_PAGE_SIZE, ...(settled ? { settled } : {}) },
          authHeaders(),
        ),
      ),
    placeholderData: keepPreviousData,
  });
}

/** The terms behind one payment; `null` when the payment is not the member's or does not exist. */
export function usePurchaseAgreement(id: string) {
  return useQuery({
    queryKey: ['billing', 'agreement', id],
    queryFn: async () => {
      try {
        return await unwrap(getPurchaseAgreement(encodeURIComponent(id), authHeaders()));
      } catch (error) {
        if (error instanceof ApiError && error.status === 404) return null;
        throw error;
      }
    },
  });
}

/** A 404 is an answer ("not yours or not there"), so it resolves to `notFound` instead of an error. */
export function useTransaction(id: string) {
  return useQuery({
    queryKey: ['billing', 'transaction', id],
    queryFn: async (): Promise<TransactionLookup> => {
      try {
        const transaction = await unwrap(getBillingTransaction(id, authHeaders()));
        return { kind: 'found', transaction };
      } catch (error) {
        if (error instanceof ApiError && error.status === 404) return { kind: 'notFound' };
        throw error;
      }
    },
  });
}
