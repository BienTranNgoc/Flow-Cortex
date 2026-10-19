/**
 * The Vietnamese dub workflow is recognised by structure, not by name or id: it is the one whose
 * last step composes the dubbed video.
 */
export function isDubWorkflow(steps: readonly { type?: string }[] | undefined): boolean {
  return steps?.at(-1)?.type === 'compose_dub';
}

export const DUB_SWITCHED_OFF = 'Vietnamese dubbing is switched off right now.';

export const SAVE_FIRST = 'Save the video to your phone or computer first, then upload it here.';
