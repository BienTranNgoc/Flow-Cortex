import type { ViewerResponse, ViewerResponseViewer } from '@flow-cortex/api-client';
import { lineLength } from '../workflow/dubSegments';

interface Viewer {
  key: ViewerResponseViewer;
  name: string;
  habit: string;
}

/** In the order that settles ties. */
const VIEWERS: readonly Viewer[] = [
  { key: 'fast_scroller', name: 'Fast scroller', habit: 'Decides in the first few lines.' },
  {
    key: 'story_follower',
    name: 'Story follower',
    habit: 'Stays while each line leads to the next.',
  },
  { key: 'detail_seeker', name: 'Detail seeker', habit: 'Wants specific, useful information.' },
  { key: 'ad_skipper', name: 'Ad skipper', habit: 'Leaves when it starts to feel like an ad.' },
  { key: 'half_listener', name: 'Half listener', habit: 'Watches while doing something else.' },
];

export interface Verdict extends Viewer {
  /** Where in the list of lines the viewer leaves; null when they watch to the end. */
  position: number | null;
  /** Null when the server hid it. */
  reason: string | null;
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
  for (const viewer of VIEWERS) {
    const found = answer.find((entry) => entry.viewer === viewer.key);
    if (!found) return null;
    const position =
      found.leavesAt === null
        ? null
        : segments.findIndex((segment) => segment.index === found.leavesAt);
    if (position === -1) return null;
    verdicts.push({ ...viewer, position, reason: found.reason });
  }
  const end = segments.length;
  return verdicts.sort((a, b) => (a.position ?? end) - (b.position ?? end));
}

export interface Headcount {
  label: string;
  count: number;
}

/** Who is still watching at the start, after each line where someone leaves, and at the end. */
export function headcounts(verdicts: readonly Verdict[]): Headcount[] {
  let count = verdicts.length;
  const points: Headcount[] = [{ label: 'Start', count }];
  const positions = new Set(verdicts.map((verdict) => verdict.position));
  for (const position of positions) {
    if (position === null) continue;
    count -= verdicts.filter((verdict) => verdict.position === position).length;
    points.push({ label: `After line ${position + 1}`, count });
  }
  if (count > 0) points.push({ label: 'End', count });
  return points;
}

export function allStay(verdicts: readonly Verdict[]): boolean {
  return verdicts.every((verdict) => verdict.position === null);
}

export function summary(verdicts: readonly Verdict[]): string {
  if (allStay(verdicts)) return 'All five watch to the end.';
  const first = verdicts[0]?.position ?? null;
  if (first !== null && verdicts.every((verdict) => verdict.position === first)) {
    return `All five leave at line ${first + 1}.`;
  }
  const staying = verdicts.filter((verdict) => verdict.position === null).length;
  return `${staying} of 5 watch to the end.`;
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
