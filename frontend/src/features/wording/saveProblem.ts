import { ApiError } from '@flow-cortex/api-client';
import { problemCodeFrom } from '../auth/useAuth';

export interface SaveProblem {
  kind: 'length' | 'not-allowed' | 'full' | 'conflict' | 'failed';
  message: string;
}

export const LENGTH_PROBLEM: SaveProblem = {
  kind: 'length',
  message: 'Use a Chinese phrase of 2 to 12 characters and wording of up to 40 characters.',
};

/** What to say when a wording was not saved. */
export function saveProblem(error: unknown): SaveProblem {
  switch (problemCodeFrom(error)) {
    case 'WORDING_LENGTH':
      return LENGTH_PROBLEM;
    case 'WORDING_NOT_ALLOWED':
      return {
        kind: 'not-allowed',
        message:
          "This looks like a price, number or name. Those change between videos, so they can't be saved.",
      };
    case 'MEMORY_FULL':
      return {
        kind: 'full',
        message: 'Your memory is full (200). Delete one to add another.',
      };
  }
  if (error instanceof ApiError && error.status === 409) {
    return {
      kind: 'conflict',
      message: error.problem?.detail ?? 'Another wording is already remembered for this phrase.',
    };
  }
  return { kind: 'failed', message: "Couldn't save. Nothing was remembered." };
}
