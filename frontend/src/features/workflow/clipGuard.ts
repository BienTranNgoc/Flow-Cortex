import type { TFunction } from 'i18next';

const CLIP_TIME_ZONE = 'Asia/Ho_Chi_Minh';

/** `HH:mm` of an ISO instant in Ho Chi Minh time, or `null` when it does not parse. */
export function clipReopenTime(reopensAt: unknown): string | null {
  if (typeof reopensAt !== 'string') {
    return null;
  }
  const instant = new Date(reopensAt);
  if (Number.isNaN(instant.getTime())) {
    return null;
  }
  return new Intl.DateTimeFormat('en-GB', {
    timeZone: CLIP_TIME_ZONE,
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  }).format(instant);
}

export function clipRegionText(t: TFunction): string {
  return t('workflow.clipGuard.regionBlocked');
}

export const CLIP_REASON_ID = 'ad-video-clip-reason';
export const CLIP_COLD_START_ID = 'ad-video-clip-cold-start';

/** The sentence for a catalogue answer that closes clips; `null` when open or the data is unusable. */
export function clipUnavailableText(
  t: TFunction,
  availability:
    | { available: boolean; reason?: string | undefined; limit?: number | undefined; reopensAt?: string | undefined }
    | undefined,
): string | null {
  if (!availability || availability.available) {
    return null;
  }
  if (availability.reason === 'REGION') {
    return clipRegionText(t);
  }
  return clipDailyLimitText(t, availability.limit, availability.reopensAt);
}

/** The daily-limit sentence, or `null` when `limit` is not a number or `reopensAt` does not parse. */
export function clipDailyLimitText(t: TFunction, limit: unknown, reopensAt: unknown): string | null {
  const time = clipReopenTime(reopensAt);
  if (typeof limit !== 'number' || !Number.isFinite(limit) || time === null) {
    return null;
  }
  return t('workflow.clipGuard.dailyLimit', { limit, time });
}
