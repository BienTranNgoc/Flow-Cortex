import {
  adjustMemberCredits,
  authHeaders,
  getMemberCredits,
  listMemberCreditLedger,
  stepUp,
  StepUpRequestPurpose,
  unwrap,
  type ListMemberCreditLedgerType,
} from '@flow-cortex/api-client';
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { dayRangeToInstants, isRangeReversed } from '../runs/dayRange';
import { userActivityKey } from '../users/useUserActivity';

export const LEDGER_PAGE_SIZE = 50;
const CREDITS_QUERY_KEY = 'memberCredits';

export interface LedgerFilters {
  readonly type: ListMemberCreditLedgerType | '';
  readonly from: string;
  readonly to: string;
}

export function useMemberCredits(userId: string) {
  return useQuery({
    queryKey: [CREDITS_QUERY_KEY, userId, 'wallet'],
    queryFn: () => unwrap(getMemberCredits(userId, authHeaders())),
    enabled: userId !== '',
  });
}

/** One member's ledger, newest first; each further page follows the previous one's cursor. */
export function useMemberCreditLedger(userId: string, filters: LedgerFilters) {
  const params = {
    ...(filters.type ? { type: filters.type } : {}),
    ...dayRangeToInstants(filters.from, filters.to),
  };
  return useInfiniteQuery({
    queryKey: [CREDITS_QUERY_KEY, userId, 'ledger', params],
    initialPageParam: undefined as string | undefined,
    queryFn: ({ pageParam }) =>
      unwrap(
        listMemberCreditLedger(
          userId,
          { ...params, limit: LEDGER_PAGE_SIZE, ...(pageParam ? { cursor: pageParam } : {}) },
          authHeaders(),
        ),
      ),
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    enabled: userId !== '' && !isRangeReversed(filters.from, filters.to),
  });
}

export interface Adjustment {
  readonly amount: number;
  readonly reason: string;
  /** Kept across retries of one adjustment, so a lost answer never moves the wallet twice. */
  readonly idempotencyKey: string;
}

/** Checks the admin's password, then sends the adjustment with the one-use proof it earned. */
export function useAdjustCredits(userId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ password, ...adjustment }: Adjustment & { password: string }) => {
      const { stepUpProof } = await unwrap(
        stepUp({ password, purpose: StepUpRequestPurpose.CREDIT_ADJUSTMENT }, authHeaders()),
      );
      return unwrap(adjustMemberCredits(userId, { ...adjustment, stepUpProof }, authHeaders()));
    },
    onSuccess: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: [CREDITS_QUERY_KEY, userId] }),
        queryClient.invalidateQueries({ queryKey: userActivityKey(userId) }),
      ]),
  });
}
