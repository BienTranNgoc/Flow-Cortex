import {
  ApiError,
  type AuthLookHistoryEntry,
  type AuthLookPeriod,
  type AuthLookPeriodLook,
} from '@flow-cortex/api-client';
import { z } from 'zod';
import { formatDateTime } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { supportProblemCode } from '../support/unwrapSupport';
import { formatVietnamTime } from '../support/vietnamTime';

export type LookId = AuthLookPeriodLook;
export const SEASONS: readonly LookId[] = ['christmas', 'tet'];

/** Vietnam is UTC+7 all year, so wall-clock input values convert by a fixed offset. */
const VN_OFFSET_MS = 7 * 60 * 60 * 1000;
const DAY_MS = 24 * 60 * 60 * 1000;

export function toVnInput(ms: number): string {
  return new Date(ms + VN_OFFSET_MS).toISOString().slice(0, 16);
}

/** The instant a `datetime-local` value names in Vietnam, whatever the browser's zone. */
export function fromVnInput(value: string): number | null {
  const ms = Date.parse(`${value}:00+07:00`);
  return Number.isNaN(ms) ? null : ms;
}

export function formatAt(value: string | number): string {
  return formatVietnamTime(new Date(value).toISOString());
}

function formatVn(ms: number, options: Intl.DateTimeFormatOptions): string {
  return formatDateTime(new Date(ms).toISOString(), activeLocale(), {
    timeZone: 'Asia/Ho_Chi_Minh',
    ...options,
  });
}

export function formatDay(ms: number): string {
  return formatVn(ms, { year: 'numeric', month: '2-digit', day: '2-digit' });
}

export function formatClock(ms: number): string {
  return formatVn(ms, { hourCycle: 'h23', hour: '2-digit', minute: '2-digit' });
}

/** An end at Vietnam midnight reads as "to the end of the day before". */
export function endReading(ms: number): { wholeDay: boolean; value: string } {
  return toVnInput(ms).endsWith('T00:00')
    ? { wholeDay: true, value: formatDay(ms - DAY_MS) }
    : { wholeDay: false, value: formatAt(ms) };
}

const SEASON_DEFAULTS: Record<LookId, { start?: string; end: string }> = {
  christmas: { end: '2027-01-02T00:00' },
  tet: { start: '2027-01-25T00:00', end: '2027-02-13T00:00' },
};

/** Input values a new period starts from; a time already past is left empty. */
export function prefill(look: LookId, nowMs: number): { start: string; end: string } {
  const { start, end } = SEASON_DEFAULTS[look];
  const ahead = (value: string) => ((fromVnInput(value) ?? 0) > nowMs ? value : '');
  // A look with no fixed first day starts at the next Vietnam midnight.
  const nextMidnight = `${toVnInput(nowMs + DAY_MS).slice(0, 10)}T00:00`;
  const fallback = !start && (fromVnInput(end) ?? 0) > (fromVnInput(nextMidnight) ?? 0);
  return { start: start ? ahead(start) : fallback ? nextMidnight : '', end: ahead(end) };
}

export type TimeProblem =
  'startRequired' | 'startPast' | 'endRequired' | 'endPast' | 'endBeforeStart';

export interface TimeProblems {
  start?: TimeProblem;
  end?: TimeProblem;
}

/** `start` is null when the dialog asks for none: the period starts now or already has a start. */
export function checkTimes(
  start: { value: string } | null,
  fixedStartMs: number,
  end: string,
  nowMs: number,
): TimeProblems {
  const problems: TimeProblems = {};
  const startMs = start ? fromVnInput(start.value) : fixedStartMs;
  if (start && startMs === null) problems.start = 'startRequired';
  else if (start && startMs !== null && startMs < nowMs) problems.start = 'startPast';
  const endMs = fromVnInput(end);
  if (endMs === null) problems.end = 'endRequired';
  else if (endMs <= nowMs) problems.end = 'endPast';
  else if (startMs !== null && !problems.start && endMs <= startMs) problems.end = 'endBeforeStart';
  return problems;
}

const periodSchema = z.object({
  id: z.string(),
  look: z.enum(['christmas', 'tet']),
  startsAt: z.string(),
  endsAt: z.string(),
  state: z.enum(['LIVE', 'UPCOMING', 'ENDED']),
  version: z.number(),
  updatedBy: z.string().nullable(),
  updatedAt: z.string(),
});

export type Refusal =
  | { kind: 'field'; field: 'start' | 'end'; problem: TimeProblem }
  | { kind: 'overlap'; period: AuthLookPeriod | null; detail: string | undefined }
  | { kind: 'stale'; period: AuthLookPeriod }
  | { kind: 'changed' | 'session' | 'forbidden' | 'unconfirmed' }
  | { kind: 'other'; detail: string | undefined };

const FIELD_REFUSALS: Record<string, { field: 'start' | 'end'; problem: TimeProblem }> = {
  auth_look_start_past: { field: 'start', problem: 'startPast' },
  auth_look_end_required: { field: 'end', problem: 'endRequired' },
  auth_look_end_past: { field: 'end', problem: 'endPast' },
  auth_look_end_before_start: { field: 'end', problem: 'endBeforeStart' },
};

/** What a failed write means; anything without a definite answer from the server is unconfirmed. */
export function readRefusal(error: unknown): Refusal {
  if (!(error instanceof ApiError) || error.status >= 500) return { kind: 'unconfirmed' };
  if (error.status === 401) return { kind: 'session' };
  if (error.status === 403) return { kind: 'forbidden' };
  if (error.status === 404) return { kind: 'changed' };
  const code = supportProblemCode(error) ?? '';
  const field = FIELD_REFUSALS[code];
  if (field) return { kind: 'field', ...field };
  const problem = error.problem as { period?: unknown } | undefined;
  const period = periodSchema.safeParse(problem?.period).data ?? null;
  const detail = error.problem?.detail;
  if (code === 'auth_look_overlap') return { kind: 'overlap', period, detail };
  if (code === 'auth_look_stale' && period) return { kind: 'stale', period };
  if (code === 'auth_look_stale' || code === 'auth_look_not_editable') return { kind: 'changed' };
  return { kind: 'other', detail };
}

export type ChangeKind = 'turnedOn' | 'scheduled' | 'endedNow' | 'endChanged' | 'deleted';

/** The history stores only values, so the kind of change is read from them and the change time. */
export function changeKind({ previousValue, newValue, changedAt }: AuthLookHistoryEntry) {
  const at = Date.parse(changedAt);
  let kind: ChangeKind = 'endChanged';
  if (!newValue) kind = 'deleted';
  else if (!previousValue) {
    kind = Date.parse(newValue.startsAt) <= at ? 'turnedOn' : 'scheduled';
  } else if (Date.parse(newValue.endsAt) <= at) kind = 'endedNow';
  return kind;
}
