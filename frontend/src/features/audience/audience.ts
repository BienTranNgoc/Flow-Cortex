import type { ViewerResponse, ViewerResponseViewer } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import { lineLength } from '../workflow/dubSegments';

/** In the order that settles ties; their names and habits are in the `audience` locale file. */
const VIEWERS: readonly ViewerResponseViewer[] = [
  'fast_scroller',
  'story_follower',
  'detail_seeker',
  'ad_skipper',
  'half_listener',
];

export interface Verdict {
  key: ViewerResponseViewer;
  /** Where in the list of lines the viewer leaves; null when they watch to the end. */
  position: number | null;
  /** Null when the server hid it. */
  reason: string | null;
}

export function viewerName(key: ViewerResponseViewer, t: TFunction): string {
  return t(`audience.viewer.${key}.name`);
}

/**
 * The five viewers, earliest to leave first. Null when one is missing or leaves at a line that is
 * not in the list, because part of an answer is never shown.
 */
export function toVerdicts(
  answer: readonly ViewerResponse[],
  segments: readonly { index: number }[],
): Verdict[] | null {
  const verdicts: Verdict[] = [];
  for (const key of VIEWERS) {
    const found = answer.find((entry) => entry.viewer === key);
    if (!found) return null;
    const position =
      found.leavesAt === null
        ? null
        : segments.findIndex((segment) => segment.index === found.leavesAt);
    if (position === -1) return null;
    verdicts.push({ key, position, reason: found.reason });
  }
  const end = segments.length;
  return verdicts.sort((a, b) => (a.position ?? end) - (b.position ?? end));
}

export interface Headcount {
  /** The start, the end, or the position of a line where someone leaves. */
  at: 'start' | 'end' | number;
  count: number;
}

/** Who is still watching at the start, after each line where someone leaves, and at the end. */
export function headcounts(verdicts: readonly Verdict[]): Headcount[] {
  let count = verdicts.length;
  const points: Headcount[] = [{ at: 'start', count }];
  const positions = new Set(verdicts.map((verdict) => verdict.position));
  for (const position of positions) {
    if (position === null) continue;
    count -= verdicts.filter((verdict) => verdict.position === position).length;
    points.push({ at: position, count });
  }
  if (count > 0) points.push({ at: 'end', count });
  return points;
}

export function headcountLabel({ at }: Headcount, t: TFunction): string {
  return typeof at === 'number'
    ? t('audience.point.afterLine', { number: at + 1 })
    : t(`audience.point.${at}`);
}

export function allStay(verdicts: readonly Verdict[]): boolean {
  return verdicts.every((verdict) => verdict.position === null);
}

export function summary(verdicts: readonly Verdict[], t: TFunction): string {
  if (allStay(verdicts)) return t('audience.summary.allStay');
  const first = verdicts[0]?.position ?? null;
  if (first !== null && verdicts.every((verdict) => verdict.position === first)) {
    return t('audience.summary.allLeave', { number: first + 1 });
  }
  const staying = verdicts.filter((verdict) => verdict.position === null).length;
  return t('audience.summary.some', { staying });
}

export function sameLines(a: readonly string[], b: readonly string[]): boolean {
  return a.length === b.length && a.every((line, position) => line === b[position]);
}

const MAX_LINES = 300;
const MAX_CHARS = 20_000;

/** Why these lines cannot be simulated; the server applies the same limits. */
export function scriptLimit(lines: readonly string[]): 'empty' | 'too-long' | null {
  if (lines.every((line) => line.trim() === '')) return 'empty';
  const chars = lines.reduce((total, line) => total + lineLength(line), 0);
  return lines.length > MAX_LINES || chars > MAX_CHARS ? 'too-long' : null;
}
