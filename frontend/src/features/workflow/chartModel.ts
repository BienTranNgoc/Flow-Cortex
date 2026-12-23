import { tableColumns, type TableRow } from './runResultModel';

export type ChartType = 'bar' | 'line' | 'pie';

export interface ChartPoint {
  readonly label: string;
  /** One value per series; null where the cell is blank. */
  readonly values: readonly (number | null)[];
}

export interface ChartData {
  readonly type: ChartType;
  readonly title: string;
  readonly series: readonly string[];
  readonly points: readonly ChartPoint[];
  readonly rows: readonly TableRow[];
  readonly columns: readonly string[];
}

export interface Slice {
  /** Null for the slice that holds every label past the last colour. */
  readonly label: string | null;
  readonly value: number;
  readonly share: number;
}

const TYPES: readonly ChartType[] = ['bar', 'line', 'pie'];
/** The colours of the chart styles; more series or slices would repeat one. */
export const MAX_SERIES = 4;
export const MAX_SLICES = 6;
/** Bars past this get too thin to read; a line stays readable for longer. */
export const POINT_LIMIT: Readonly<Record<ChartType, number>> = { bar: 60, line: 500, pie: 1000 };
export const TICK_FORMAT: Intl.NumberFormatOptions = {
  notation: 'compact',
  maximumFractionDigits: 2,
};

const isRecord = (value: unknown): value is Record<string, unknown> =>
  typeof value === 'object' && value !== null && !Array.isArray(value);

const isText = (value: unknown): value is string => typeof value === 'string';

function finite(value: unknown): number | null {
  return typeof value === 'number' && Number.isFinite(value) ? value : null;
}

/** The chart a `table.chart` step wrote, or null when the text is not one. */
export function parseChart(text: string | undefined): ChartData | null {
  let parsed: unknown;
  try {
    parsed = JSON.parse(text ?? '');
  } catch {
    return null;
  }
  if (!isRecord(parsed) || !isRecord(parsed.chart) || !Array.isArray(parsed.rows)) return null;
  const { type, title, label, values } = parsed.chart;
  const rows: unknown[] = parsed.rows;
  const known = TYPES.find((candidate) => candidate === type);
  if (!known || !isText(label) || !Array.isArray(values) || !values.every(isText)) return null;
  if (values.length === 0 || values.length > MAX_SERIES || !rows.every(isRecord)) return null;
  const points = rows.map((row) => ({
    label: isText(row[label]) ? row[label] : '',
    values: values.map((column) => finite(row[column])),
  }));
  // A share of a negative or an empty total means nothing, so such a pie is drawn as bars.
  const shares = points.map((point) => point.values[0] ?? 0);
  const drawable = shares.every((value) => value >= 0) && shares.some((value) => value > 0);
  return {
    type: known === 'pie' && !drawable ? 'bar' : known,
    title: isText(title) ? title : '',
    series: values,
    points,
    rows: rows as TableRow[],
    columns: tableColumns(rows as TableRow[]),
  };
}

/** Below this a number has too few digits left to divide, so the axis reads it as zero. */
const TINY = 1e-290;
/** Values closer together than this share of their size get an axis as if they were one value. */
const SAME = 1e-10;

/**
 * Round axis values that cover `min` to `max`, about `count` of them: always at least two, all finite and all
 * different, for any finite input.
 */
export function axisTicks(min: number, max: number, count = 5): number[] {
  let [low, high] = [Math.min(min, max), Math.max(min, max)].map((value) =>
    Math.abs(value) < TINY ? 0 : value,
  ) as [number, number];
  const size = Math.max(Math.abs(low), Math.abs(high));
  if (high - low <= size * SAME) {
    // One value has no span of its own: the axis gets some room on the side of zero, where it cannot overflow.
    const room = Math.max(1, size / 100);
    if (low > 0) low = Math.max(0, high - room);
    else high = low < 0 ? Math.min(0, low + room) : room;
  }
  const rough = high / count - low / count;
  const power = 10 ** Math.floor(Math.log10(rough));
  const step = [1, 2, 5].map((factor) => factor * power).find((s) => s >= rough) ?? 10 * power;
  const first = Math.floor(low / step);
  const last = Math.ceil(high / step);
  return Array.from({ length: last - first + 1 }, (_, index) => {
    const tick = Number(((first + index) * step).toPrecision(12));
    return Math.max(-Number.MAX_VALUE, Math.min(Number.MAX_VALUE, tick));
  });
}

/** How far along the axis of `ticks` a value lies, 0 to 1; halved first, so the longest span does not overflow. */
export function axisShare(value: number, ticks: readonly number[]): number {
  const low = ticks[0]! / 2;
  const share = (value / 2 - low) / (ticks[ticks.length - 1]! / 2 - low);
  return Math.max(0, Math.min(1, share));
}

/** The axis of the drawn points; bars always start at zero, a line covers what its values span. */
export function chartTicks(type: ChartType, points: readonly ChartPoint[]): number[] {
  const values = points.flatMap((point) => point.values.filter((value) => value !== null));
  if (type === 'bar' || values.length === 0) values.push(0);
  return axisTicks(
    values.reduce((low, value) => Math.min(low, value)),
    values.reduce((high, value) => Math.max(high, value)),
  );
}

/** The largest slices first; what does not get a colour of its own is one last slice. */
export function pieSlices(points: readonly ChartPoint[]): Slice[] {
  const parts = points
    .map((point) => ({ label: point.label as string | null, value: point.values[0] ?? 0 }))
    .filter((part) => part.value > 0)
    .sort((a, b) => b.value - a.value);
  // Added up as parts of the largest one, so the total of very large values does not overflow.
  const largest = parts[0]?.value ?? 1;
  const sum = (list: typeof parts) => list.reduce((total, part) => total + part.value / largest, 0);
  const total = sum(parts);
  const shown = parts.length > MAX_SLICES ? parts.slice(0, MAX_SLICES - 1) : parts;
  const slices: Slice[] = shown.map((part) => ({ ...part, share: part.value / largest / total }));
  const others = parts.slice(shown.length);
  if (others.length > 0) {
    const value = others.reduce((all, part) => Math.min(Number.MAX_VALUE, all + part.value), 0);
    slices.push({ label: null, value, share: sum(others) / total });
  }
  return slices;
}
