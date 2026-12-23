import { z } from 'zod';

/** Characters a Vietnamese line can be read at per second; the server applies the same rate. */
const CHARS_PER_SECOND = 13;

const segmentSchema = z
  .object({
    index: z.number().int(),
    startMs: z.number().int(),
    endMs: z.number().int(),
    zh: z.string(),
    /** Lines without a translation yet are corrected in the plain form: here Chinese is read-only. */
    vi: z.string(),
    /** Remembered wordings offered for this line; unreadable ones must not cost the whole review. */
    rules: z
      .array(z.object({ zh: z.string(), vi: z.string() }))
      .optional()
      .catch(undefined),
  })
  .passthrough();

export type DubSegment = z.infer<typeof segmentSchema>;

/** What the member entered for a sales video; `price` as the lines should say it. */
const salesSchema = z.object({
  product: z.string().optional(),
  price: z.string().optional(),
  offer: z.string().optional(),
  priceMissing: z.boolean(),
});

/** The translated lines a dub review holds, either `{ segments: [...] }` or the list alone. */
export interface SegmentPayload {
  /** The parsed payload as received, so an approval sends back everything but the `vi` lines. */
  root: unknown;
  segments: DubSegment[];
  /** Absent for a plain dub. */
  sales: z.infer<typeof salesSchema> | undefined;
}

export function parseSegmentPayload(payload: string | undefined): SegmentPayload | null {
  if (!payload) return null;
  let root: unknown;
  try {
    root = JSON.parse(payload);
  } catch {
    return null;
  }
  const list = Array.isArray(root)
    ? root
    : typeof root === 'object' && root !== null && 'segments' in root
      ? root.segments
      : undefined;
  const parsed = z.array(segmentSchema).min(1).safeParse(list);
  if (!parsed.success) return null;
  const sales =
    typeof root === 'object' && root !== null && 'sales' in root
      ? salesSchema.safeParse(root.sales).data
      : undefined;
  return { root, segments: parsed.data, sales };
}

/** The longest line a segment's time can be read in, counted as the server counts it. */
export function lineLimit(segment: Pick<DubSegment, 'startMs' | 'endMs'>): number {
  return Math.floor((CHARS_PER_SECOND * (segment.endMs - segment.startMs)) / 1000);
}

export function lineLength(line: string): number {
  return Array.from(line.normalize('NFC')).length;
}

/** `m:ss.s`, e.g. 500 → `0:00.5`. */
export function formatClock(ms: number): string {
  const tenths = Math.round(ms / 100);
  const minutes = Math.floor(tenths / 600);
  const seconds = (tenths % 600) / 10;
  return `${minutes}:${seconds.toFixed(1).padStart(4, '0')}`;
}

/**
 * The approved payload: the original with each `vi` replaced. `edited` is the server's to set,
 * so whatever the original carried for it is left out.
 */
export function reviewedPayload(payload: SegmentPayload, lines: readonly string[]): string {
  const segments = payload.segments.map((segment, position) => {
    const { edited: _edited, ...kept } = segment as DubSegment & { edited?: unknown };
    return { ...kept, vi: lines[position] ?? '' };
  });
  const root =
    Array.isArray(payload.root) || typeof payload.root !== 'object' || payload.root === null
      ? segments
      : { ...payload.root, segments };
  return JSON.stringify(root);
}

const SEGMENT_KEY = /^segments\[(\d+)\]/;

/** What a refused approval said about the lines: per position, and about the list as a whole. */
export interface SegmentRefusal {
  lines: Map<number, string>;
  whole: string | undefined;
}

export function segmentRefusal(
  errors: Record<string, string> | undefined,
  count: number,
): SegmentRefusal | null {
  if (!errors) return null;
  const lines = new Map<number, string>();
  let whole: string | undefined;
  for (const [key, message] of Object.entries(errors)) {
    const position = SEGMENT_KEY.exec(key)?.[1];
    if (position !== undefined && Number(position) < count) {
      if (!lines.has(Number(position))) lines.set(Number(position), message);
    } else if (key.startsWith('segments') || key === 'reviewedPayload') {
      whole ??= message;
    }
  }
  return lines.size > 0 || whole ? { lines, whole } : null;
}
