import { useInfiniteQuery } from '@tanstack/react-query';
import { authHeaders, listCreditLedger, unwrap } from '@flow-cortex/api-client';
import { isReversed, ledgerParams, type LedgerFilters } from './ledgerRules';

export const LEDGER_PAGE_SIZE = 50;

/** The member's own ledger entries, newest first; each further page follows the previous one's cursor. */
export function useCreditLedger(filters: LedgerFilters, enabled: boolean) {
  const params = ledgerParams(filters);
  return useInfiniteQuery({
    queryKey: ['credits', 'ledger', params],
    initialPageParam: undefined as string | undefined,
    queryFn: ({ pageParam }) =>
      unwrap(
        listCreditLedger(
          { ...params, limit: LEDGER_PAGE_SIZE, ...(pageParam ? { cursor: pageParam } : {}) },
          authHeaders(),
        ),
      ),
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    enabled: enabled && !isReversed(filters),
  });
}
