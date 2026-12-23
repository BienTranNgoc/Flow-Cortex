import { ApiError } from '@flow-cortex/api-client';
import { problemCodeFrom } from '../auth/useAuth';

export const EMPTY_SCRIPT = 'audience.problem.empty';
export const LONG_SCRIPT = 'audience.problem.tooLong';

export interface AudienceProblem {
  messageKey: string;
  /** What helps: the same lines again, only other lines, or loading the run anew. */
  next: 'retry' | 'edit' | 'reload';
}

export function unusableAnswer(hasResult: boolean): AudienceProblem {
  return {
    messageKey: hasResult ? 'audience.problem.unusableAgain' : 'audience.problem.unusable',
    next: 'retry',
  };
}

export function audienceProblem(error: unknown, hasResult: boolean): AudienceProblem {
  switch (problemCodeFrom(error)) {
    case 'answer_unusable':
      return unusableAnswer(hasResult);
    case 'provider_quota_exceeded':
      return { messageKey: 'audience.problem.quota', next: 'edit' };
    case 'NOTHING_TO_READ':
      return { messageKey: EMPTY_SCRIPT, next: 'edit' };
    case 'SCRIPT_TOO_LONG':
      return { messageKey: LONG_SCRIPT, next: 'edit' };
  }
  if (error instanceof ApiError && error.status === 409) {
    return { messageKey: 'audience.problem.decided', next: 'reload' };
  }
  if (error instanceof ApiError && error.status === 429) {
    return { messageKey: 'audience.problem.tooOften', next: 'retry' };
  }
  return { messageKey: 'audience.problem.failed', next: 'retry' };
}
