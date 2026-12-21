import type { MediaJobResponse } from '@flow-cortex/api-client';

/** `text` is shown as received; `labelKey` is an i18n key the page translates. */
export type JobDetail =
  | {
      text: string;
      /** The engine's own words under an error code, for operators. */
      message?: string;
      marker: false;
    }
  | {
      labelKey: string;
      /** True when the reaper is about to close this step. */
      marker: boolean;
    };

export function effectiveJobDeadline(job: MediaJobResponse) {
  if (!job.pickedUpAt) {
    return { at: job.queueDeadline ?? undefined, reason: 'queueTimeoutPending' } as const;
  }
  if (
    job.runDeadline &&
    (!job.leaseUntil || Date.parse(job.runDeadline) < Date.parse(job.leaseUntil))
  ) {
    return { at: job.runDeadline, reason: 'runTimeoutPending' } as const;
  }
  return { at: job.leaseUntil ?? undefined, reason: 'leaseExpired' } as const;
}

/**
 * What an operator needs to know about a step beyond its status. Mirrors the backend reaper's rule
 * (`LeaseReaper.Reason.of`): an unpicked step is bound by its queue deadline; a picked-up one by its
 * lease and its run deadline, and when both have passed the earlier one wins.
 */
export function jobDetail(job: MediaJobResponse, now: number): JobDetail {
  if (job.status === 'error') {
    if (job.errorCode && job.errorMessage) {
      return { text: job.errorCode, message: job.errorMessage, marker: false };
    }
    return { text: job.errorCode ?? job.errorMessage ?? '—', marker: false };
  }
  if (job.status !== 'running') {
    return { text: '—', marker: false };
  }
  const deadline = effectiveJobDeadline(job);
  if (deadline.at && Date.parse(deadline.at) < now) {
    return { labelKey: `mediaJobs.detail.${deadline.reason}`, marker: true };
  }
  return {
    labelKey: job.pickedUpAt ? 'mediaJobs.detail.running' : 'mediaJobs.detail.waiting',
    marker: false,
  };
}
