import {
  ApiError,
  authHeaders,
  getTopupCredit,
  skipPlanTime,
  SkipPlanTimeRequestTo,
  unwrap,
} from '@flow-cortex/api-client';
import { useMutation, useQueryClient, type QueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { problemDetailOf } from '../../lib/problemMessage';
import { readBalance } from '../credits/useBalance';
import { RUNNING_PLAN_KEY } from './plans';
import { topupCreditKey } from './useTopups';

const READ_MS = 1_000;
const MAX_READS = 10;

/** What the wallet has to show after a period was skipped to its end. */
interface Awaited {
  /** The payment of the plan that started, when one was waiting. */
  readonly paymentId: string | undefined;
  /** The period that ended, when none was. */
  readonly periodId: string | undefined;
}

async function arrived(queryClient: QueryClient, awaited: Awaited): Promise<boolean> {
  const { paymentId, periodId } = awaited;
  if (paymentId) {
    const credit = await queryClient
      .fetchQuery({
        queryKey: topupCreditKey(paymentId),
        queryFn: () => unwrap(getTopupCredit(paymentId, authHeaders())),
        staleTime: 0,
      })
      .catch(() => undefined);
    await readBalance(queryClient);
    return credit?.credited === true;
  }
  const wallet = await readBalance(queryClient);
  return (
    wallet?.planBalance === 0 ||
    (periodId !== undefined && wallet?.lastPlanExpiry?.periodId === periodId)
  );
}

function refreshRecords(queryClient: QueryClient) {
  void queryClient.invalidateQueries({ queryKey: ['credits', 'ledger'] });
  void queryClient.invalidateQueries({ queryKey: ['billing', 'transactions'] });
  void queryClient.invalidateQueries({ queryKey: ['billing', 'transaction'] });
}

/**
 * The time skip. The wallet changes a moment after a period ends, so it is read again until it shows the change,
 * at most ten times, and no longer once the page is left.
 */
export function usePlanSkip() {
  const queryClient = useQueryClient();
  const [awaited, setAwaited] = useState<Awaited | null>(null);
  const mutation = useMutation({
    mutationFn: (to: SkipPlanTimeRequestTo) => unwrap(skipPlanTime({ to }, authHeaders())),
    onMutate: () => setAwaited(null),
    onSuccess: (answer, to) => {
      // The skip answers as the running-plan read does.
      queryClient.setQueryData(RUNNING_PLAN_KEY, answer);
      void readBalance(queryClient);
      refreshRecords(queryClient);
      if (to === SkipPlanTimeRequestTo.period_end) {
        setAwaited({ paymentId: answer.plan?.paymentId, periodId: answer.ended?.periodId });
      }
    },
    onError: (error) => {
      // A refusal about the running plan means the one on screen is out of date.
      if (error instanceof ApiError && error.status === 409) {
        void queryClient.invalidateQueries({ queryKey: RUNNING_PLAN_KEY });
      }
    },
  });

  useEffect(() => {
    if (!awaited) return undefined;
    let reads = 0;
    let left = false;
    let timer = window.setTimeout(read, READ_MS);
    async function read() {
      reads += 1;
      const done = await arrived(queryClient, awaited!);
      if (left) return;
      if (done || reads >= MAX_READS) refreshRecords(queryClient);
      else timer = window.setTimeout(read, READ_MS);
    }
    return () => {
      left = true;
      window.clearTimeout(timer);
    };
  }, [awaited, queryClient]);

  const { error } = mutation;
  const status = error instanceof ApiError ? error.status : undefined;
  return {
    skip: (to: SkipPlanTimeRequestTo) => {
      if (!mutation.isPending) mutation.mutate(to);
    },
    busy: mutation.isPending ? mutation.variables : undefined,
    moved: mutation.isSuccess,
    off: status === 503,
    failed: mutation.isError && status !== 503,
    // Only a refusal carries words meant for the member.
    detail: status === 409 ? problemDetailOf(error) : undefined,
  };
}
