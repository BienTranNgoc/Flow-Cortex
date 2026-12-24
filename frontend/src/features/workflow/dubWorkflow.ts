import type { RunStepResponse } from '@flow-cortex/api-client';

/**
 * The Vietnamese dub workflow is recognised by structure, not by name or id: it is the one whose
 * last step composes the dubbed sales video.
 */
export function isDubWorkflow(steps: readonly { type?: string }[] | undefined): boolean {
  return steps?.at(-1)?.type === 'compose_sales_dub';
}

/** Step errors a dub run says in its own words, whichever step hit them. */
const DUB_STEP_ERRORS: ReadonlySet<string> = new Set([
  'run_timeout',
  'APPROVAL_REJECTED',
  'duration_exceeded',
  'no_audio_stream',
  'dub_disabled',
]);

/** The i18n key of a dub run's own sentence for `code`, or null when the general one applies. */
export function dubStepErrorKey(code: string | undefined): string | null {
  return code && DUB_STEP_ERRORS.has(code) ? `dub.stepError.${code}` : null;
}

/** A finished dub's result: the first video its last step stored, with that step's order. */
export function dubVideo(steps: readonly RunStepResponse[]) {
  const last = steps.at(-1);
  const video = last?.outputs?.find((output) => output.mime?.startsWith('video/'));
  return video && last?.stepOrder !== undefined
    ? { stepOrder: last.stepOrder, name: video.name }
    : null;
}
