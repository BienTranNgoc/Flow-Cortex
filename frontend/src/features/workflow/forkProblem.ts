import { ApiError } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import i18n from '../../lib/i18n';

/** What the page does besides showing the alert (design D-6, rows S1-3 to S1-9). */
export type ForkEffect = 'none' | 'gone' | 'refetch' | 'hide';

export interface ForkProblem {
  readonly message: string;
  /** One line per unresolved step reference, in step order. */
  readonly lines: readonly string[];
  readonly effect: ForkEffect;
}

const STEP_CONFIG = /^step(\d+)\.config$/;

function codeOf(error: ApiError): string | undefined {
  return error.problem?.code;
}

function unresolvedSteps(error: ApiError): number[] {
  return Object.keys(error.problem?.errors ?? {})
    .flatMap((key) => {
      const step = STEP_CONFIG.exec(key)?.[1];
      return step ? [Number(step)] : [];
    })
    .sort((a, b) => a - b);
}

/**
 * Maps a refused `POST /workflows/{id}/fork` to the alert text and the follow-up. 403, 404 and 409
 * carry no `code`, so they are read by status; the 422 answers by `code`. Anything else (5xx,
 * network, an unknown 4xx) is the generic failure.
 */
export function forkProblem(error: unknown, t: TFunction = i18n.t): ForkProblem {
  const failed: ForkProblem = { message: t('workflowActions.fork.failed'), lines: [], effect: 'none' };
  if (!(error instanceof ApiError)) return failed;

  if (error.status === 404) {
    return { message: t('workflowActions.fork.gone'), lines: [], effect: 'gone' };
  }
  if (error.status === 403) {
    return { message: t('workflowActions.fork.notAllowed'), lines: [], effect: 'refetch' };
  }
  if (error.status === 409) {
    return { message: t('workflowActions.fork.fixed'), lines: [], effect: 'hide' };
  }
  if (error.status === 422) {
    switch (codeOf(error)) {
      case 'CANNOT_FORK_OWN':
        return { message: t('workflowActions.fork.own'), lines: [], effect: 'refetch' };
      case 'CANNOT_FORK_CONNECTOR_STEP':
        return { message: t('workflowActions.fork.connector'), lines: [], effect: 'none' };
      case 'FORK_REFERENCE_UNRESOLVED':
        return {
          message: t('workflowActions.fork.referenceUnresolved'),
          lines: unresolvedSteps(error).map((n) => t('workflowActions.fork.referenceLine', { n })),
          effect: 'none',
        };
      default:
        return failed;
    }
  }
  return failed;
}
