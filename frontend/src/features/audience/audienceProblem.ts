import { ApiError } from '@flow-cortex/api-client';
import { problemCodeFrom } from '../auth/useAuth';

export const EMPTY_SCRIPT = 'Add text to at least one line first.';
export const LONG_SCRIPT = 'This script is too long to simulate. You can still approve it.';

export interface AudienceProblem {
  message: string;
  /** What helps: the same lines again, only other lines, or loading the run anew. */
  next: 'retry' | 'edit' | 'reload';
}

export function unusableAnswer(hasResult: boolean): AudienceProblem {
  return {
    message: hasResult
      ? "The AI's answer couldn't be used, so the previous result stays. You can still approve."
      : "The AI's answer couldn't be used, so nothing is shown. You can still approve.",
    next: 'retry',
  };
}

export function audienceProblem(error: unknown, hasResult: boolean): AudienceProblem {
  switch (problemCodeFrom(error)) {
    case 'answer_unusable':
      return unusableAnswer(hasResult);
    case 'provider_quota_exceeded':
      return {
        message: 'The free AI limit is used up for now. You can still edit and approve.',
        next: 'edit',
      };
    case 'NOTHING_TO_READ':
      return { message: EMPTY_SCRIPT, next: 'edit' };
    case 'SCRIPT_TOO_LONG':
      return { message: LONG_SCRIPT, next: 'edit' };
  }
  if (error instanceof ApiError && error.status === 409) {
    return { message: 'This video is no longer waiting for review.', next: 'reload' };
  }
  return {
    message:
      "The simulation didn't work this time. Your lines are unchanged and you can still approve.",
    next: 'retry',
  };
}
