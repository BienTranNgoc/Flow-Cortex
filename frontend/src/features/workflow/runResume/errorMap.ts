import { ApiError } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import i18n from '../../../lib/i18n';
import { problemDetailOf } from '../../../lib/problemMessage';
import { startProblem } from '../startProblem';

export type ResumeRoute = 'retry' | 'reset' | 'execute' | 'retryRun';

/** What the view does besides showing the text (design D-6, rows S5-1 to S5-19). */
export type ResumeEffect =
  | 'none'
  /** The cached run is stale: read it again. */
  | 'refetch'
  /** The run or its workflow is gone: error block, no Retry. */
  | 'gone'
  /** Retry cannot work for this step: remove it. */
  | 'hideRetry'
  /** Neither Retry nor Reset can work for this step: remove both. */
  | 'hideRetryReset'
  /** A Ad Video run cannot be retried here: remove the control. */
  | 'hideControl'
  /** The run's start files expired: offer a link to start a new run. */
  | 'startNew';

export interface ResumeProblem {
  readonly message: string;
  readonly effect: ResumeEffect;
  /** Set for a refusal for credits; "Run anyway" only for a positive balance (S5-1, S5-17). */
  readonly credits?: { readonly canAcknowledge: boolean };
  /** Set when the new run would send again what an earlier one sent or may have sent: the member confirms first. */
  readonly repeatsDelivery?: boolean;
  /** Set when the server named the `fromStepOrder` field: the text goes under the select (S5-15). */
  readonly field?: 'fromStepOrder';
  /** The server's own text, shown beside a mapped message that asks for it (S5-2). */
  readonly detail?: string;
}

function problem(
  t: TFunction,
  key: string,
  effect: ResumeEffect = 'none',
  extra: Partial<Omit<ResumeProblem, 'message' | 'effect'>> = {},
): ResumeProblem {
  return { message: t(`runResume.errors.${key}`), effect, ...extra };
}

/** 409 and 404 are told apart by the machine `code` the server sends with each (design D-6). */
function byCode(code: string | undefined, t: TFunction): ResumeProblem | undefined {
  switch (code) {
    case 'workflow.run.notFound':
      return problem(t, 'runGone', 'gone');
    case 'workflow.runStep.notFound':
      return problem(t, 'stepGone', 'refetch');
    case 'workflow.notFound':
      return problem(t, 'workflowGone', 'gone');
    case 'workflow.run.notFailed':
    case 'workflow.runStep.notFailed':
    case 'workflow.run.notResumable':
    case 'workflow.run.notFinished':
      return problem(t, 'stateChanged', 'refetch');
    case 'workflow.runStep.notPending':
    case 'workflow.runStep.notNext':
      return problem(t, 'notNext', 'refetch');
    case 'workflow.runStep.notRetryable':
      return problem(t, 'notRetryable', 'hideRetry');
    case 'workflow.runStep.attemptLimit':
      return problem(t, 'attemptLimit', 'hideRetryReset');
    case 'workflow.runStep.itemsRunning':
      return problem(t, 'itemsRunning');
    case 'workflow.runStep.siblingClipFailed':
      return problem(t, 'siblingClipFailed');
    case 'workflow.run.retry.objectGone':
      return problem(t, 'objectGone', 'startNew');
    default:
      return undefined;
  }
}

function unprocessable(error: ApiError, t: TFunction): ResumeProblem | undefined {
  const code = error.problem?.code;
  if (code === 'WORKFLOW_RETRY_FROM_INVALID') {
    return problem(t, 'fromInvalid', 'none', { field: 'fromStepOrder' });
  }
  if (code === 'DELIVERY_REPEAT_UNCONFIRMED') {
    const message = problemDetailOf(error) ?? t('runResume.errors.repeat');
    return { message, effect: 'none', repeatsDelivery: true };
  }
  if (code === 'WORKFLOW_INCOMPLETE' || code === 'CONNECTOR_STEP_NOT_OWNER') {
    const detail = problemDetailOf(error);
    return problem(t, 'incomplete', 'none', detail ? { detail } : {});
  }
  return undefined;
}

/**
 * Maps a refused retry, reset, execute or run-retry call to its text and follow-up. 402 and 422 are
 * read by `code`, 404 and 409 by the `code` the server adds to each of them, 400 by route, 503 by
 * status. A status with no row shows the server detail, else the generic failure. Never branches on
 * the text of `detail`.
 */
export function resumeProblem(
  error: unknown,
  route: ResumeRoute,
  t: TFunction = i18n.t,
): ResumeProblem {
  if (!(error instanceof ApiError)) return problem(t, 'failed');

  switch (error.status) {
    case 400:
      if (route === 'retryRun') return problem(t, 'adVideo', 'hideControl');
      break;
    case 402:
      if (error.problem?.code === 'INSUFFICIENT_CREDITS') {
        const credits = startProblem(error, undefined, t);
        const canAcknowledge = credits.kind === 'credits' && credits.canRunAnyway;
        return {
          message: credits.kind === 'credits' ? credits.message : t('runResume.errors.credits'),
          effect: 'none',
          credits: { canAcknowledge },
        };
      }
      break;
    case 404:
    case 409: {
      const mapped = byCode(error.problem?.code, t);
      if (mapped) return mapped;
      if (error.status === 404) return problem(t, 'runGone', 'gone');
      break;
    }
    case 422: {
      const mapped = unprocessable(error, t);
      if (mapped) return mapped;
      break;
    }
    case 503:
      return problem(t, 'executionDisabled');
    default:
      break;
  }
  if (error.status >= 500) return problem(t, 'failed');
  return { message: problemDetailOf(error) ?? t('runResume.errors.failed'), effect: 'none' };
}
