import { ApiError } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import { problemCodeFrom } from '../auth/useAuth';

export interface SaveProblem {
  kind: 'length' | 'notAllowed' | 'full' | 'conflict' | 'failed';
  /** The server's own sentence, which names the wording already remembered. */
  detail?: string | undefined;
}

export const LENGTH_PROBLEM: SaveProblem = { kind: 'length' };

/** Why a wording was not saved. */
export function saveProblem(error: unknown): SaveProblem {
  switch (problemCodeFrom(error)) {
    case 'WORDING_LENGTH':
      return LENGTH_PROBLEM;
    case 'WORDING_NOT_ALLOWED':
      return { kind: 'notAllowed' };
    case 'MEMORY_FULL':
      return { kind: 'full' };
  }
  return error instanceof ApiError && error.status === 409
    ? { kind: 'conflict', detail: error.problem?.detail }
    : { kind: 'failed' };
}

export function saveProblemText({ kind, detail }: SaveProblem, t: TFunction): string {
  return detail ?? t(`wording.problem.${kind}`);
}
