import { useMutation, useQueryClient } from '@tanstack/react-query';
import {
  authHeaders,
  executeRunStep,
  resetRunStep,
  retryRun,
  retryRunStep,
  unwrap,
} from '@flow-cortex/api-client';
import type { RunResponse } from '@flow-cortex/api-client';
import { invalidateBalance } from '../credits/useBalance';
import { resumeProblem, type ResumeEffect, type ResumeRoute } from './runResume/errorMap';

/** Sent only after the member chose "Run anyway"; otherwise the call carries no body. */
export interface Acknowledge {
  readonly acknowledgeCost?: boolean;
}

/** What the member confirmed for a new run: its cost, and sending an earlier run's messages again. */
export interface AcknowledgeRun extends Acknowledge {
  readonly acknowledgeRepeat?: boolean;
}

function body(options: Acknowledge | undefined) {
  return options?.acknowledgeCost === true ? { acknowledgeCost: true } : undefined;
}

/**
 * Refusals that mean the cached run no longer matches the server (changed state, a step that cannot
 * be retried, or a run or workflow that is gone): the run is read again, so the page shows what the
 * server holds, an error block when the run is gone.
 */
const staleEffects: ReadonlySet<ResumeEffect> = new Set<ResumeEffect>([
  'refetch',
  'gone',
  'hideRetry',
  'hideRetryReset',
]);

/**
 * A step call whose answer is the run itself: it replaces the cached copy the run page reads, and
 * the balance is marked stale because a retry or execute may charge. A refusal that shows the
 * cached run is stale reloads it.
 */
function useStepResume(
  runId: string,
  route: ResumeRoute,
  call: (stepId: string, options: Acknowledge | undefined) => Promise<RunResponse>,
) {
  const queryClient = useQueryClient();
  const runKey = ['runs', runId];
  return useMutation({
    mutationFn: ({ stepId, ...options }: { stepId: string } & Acknowledge) => call(stepId, options),
    onMutate: () => queryClient.cancelQueries({ queryKey: runKey, exact: true }),
    onSuccess: (run) => {
      queryClient.setQueryData(runKey, run);
      return invalidateBalance(queryClient);
    },
    onError: (error) => {
      if (staleEffects.has(resumeProblem(error, route).effect)) {
        return queryClient.invalidateQueries({ queryKey: runKey, exact: true });
      }
      return undefined;
    },
  });
}

export function useRetryStep(runId: string) {
  return useStepResume(runId, 'retry', (stepId, options) =>
    unwrap(retryRunStep(runId, stepId, body(options), authHeaders())),
  );
}

export function useResetStep(runId: string) {
  return useStepResume(runId, 'reset', (stepId) =>
    unwrap(resetRunStep(runId, stepId, authHeaders())),
  );
}

export function useExecuteStep(runId: string) {
  return useStepResume(runId, 'execute', (stepId, options) =>
    unwrap(executeRunStep(runId, stepId, body(options), authHeaders())),
  );
}

/** Starts a new run from a finished one; the answer is that new run, kept under its own key. */
export function useRetryRun(runId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({
      fromStepOrder,
      acknowledgeCost,
      acknowledgeRepeat,
    }: { fromStepOrder?: number } & AcknowledgeRun) => {
      const request = {
        ...(fromStepOrder === undefined ? {} : { fromStepOrder }),
        ...(acknowledgeCost === true ? { acknowledgeCost: true } : {}),
        ...(acknowledgeRepeat === true ? { acknowledgeRepeat: true } : {}),
      };
      return unwrap(
        retryRun(runId, Object.keys(request).length === 0 ? undefined : request, authHeaders()),
      );
    },
    onSuccess: (run) => {
      queryClient.setQueryData(['runs', run.id], run);
      return invalidateBalance(queryClient);
    },
    onError: (error) => {
      if (staleEffects.has(resumeProblem(error, 'retryRun').effect)) {
        return queryClient.invalidateQueries({ queryKey: ['runs', runId], exact: true });
      }
      return undefined;
    },
  });
}
