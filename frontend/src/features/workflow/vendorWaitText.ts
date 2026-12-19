import type { RunStepVendorWaitResponse } from '@flow-cortex/api-client';

export interface VendorWaitText {
  /** i18n key of the sentence for the phase. */
  sentenceKey: string;
  params?: { n: number };
  /** The estimate as `7–11` or `1` (minutes), or `null` when the provider gave none. */
  eta: string | null;
  /** Whether to tell the member they may close the page: the clip has not started rendering yet. */
  closeHint: boolean;
}

/** The estimate in whole minutes, each end rounded up to at least 1; `null` without a usable upper end. */
export function etaMinutesText(
  etaMinSeconds: number | undefined,
  etaMaxSeconds: number | undefined,
): string | null {
  if (etaMaxSeconds === undefined || etaMaxSeconds <= 0) {
    return null;
  }
  const high = Math.max(1, Math.ceil(etaMaxSeconds / 60));
  const low = Math.min(high, Math.max(1, Math.ceil((etaMinSeconds ?? etaMaxSeconds) / 60)));
  return low === high ? `${high}` : `${low}–${high}`;
}

/** What the clip card says for the provider's wait state; pure, so it changes only with `vendorWait`. */
export function describeVendorWait(wait: RunStepVendorWaitResponse): VendorWaitText {
  const eta = etaMinutesText(wait.etaMinSeconds, wait.etaMaxSeconds);
  const base = 'workflow.step.activity.wait';
  if (wait.phase === 'in_queue') {
    const ahead = wait.queuePosition ?? 0;
    return ahead > 0
      ? { sentenceKey: `${base}.in_queue`, params: { n: ahead }, eta, closeHint: true }
      : { sentenceKey: `${base}.in_queue_plain`, eta, closeHint: true };
  }
  return {
    sentenceKey: `${base}.${wait.phase}`,
    eta,
    closeHint: wait.phase !== 'rendering',
  };
}
