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
