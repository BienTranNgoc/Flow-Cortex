import type { ScheduleResponse, SetScheduleRequest } from '@flow-cortex/api-client';

export type Frequency = 'daily' | 'weekly' | 'monthly';
export type Weekday =
  | 'monday'
  | 'tuesday'
  | 'wednesday'
  | 'thursday'
  | 'friday'
  | 'saturday'
  | 'sunday';

export const FREQUENCIES: readonly Frequency[] = ['daily', 'weekly', 'monthly'];
export const WEEKDAYS: readonly Weekday[] = [
  'monday',
  'tuesday',
  'wednesday',
  'thursday',
  'friday',
  'saturday',
  'sunday',
];

/** 1 to 28 so every month has the day (the server refuses 29 to 31). */
export const DAYS_OF_MONTH: readonly number[] = Array.from({ length: 28 }, (_, i) => i + 1);

/** The 96 options of a 15-minute grid, `HH:mm`; the server accepts only minutes 00, 15, 30 and 45. */
export const TIME_OPTIONS: readonly string[] = Array.from({ length: 96 }, (_, i) => {
  const hours = String(Math.floor(i / 4)).padStart(2, '0');
  const minutes = String((i % 4) * 15).padStart(2, '0');
  return `${hours}:${minutes}`;
});

export const DEFAULT_TIMEZONE = 'Asia/Ho_Chi_Minh';
export const DEFAULT_TIME = '08:00';
/** The server limit of the input text. */
export const INPUT_LIMIT = 10_000;

export interface ScheduleFormValues {
  frequency: Frequency;
  dayOfWeek: Weekday;
  dayOfMonth: number;
  time: string;
  timezone: string;
  input: string;
  acknowledgeCost: boolean;
  active: boolean;
}

export const EMPTY_FORM: ScheduleFormValues = {
  frequency: 'daily',
  dayOfWeek: 'monday',
  dayOfMonth: 1,
  time: DEFAULT_TIME,
  timezone: DEFAULT_TIMEZONE,
  input: '',
  acknowledgeCost: false,
  active: true,
};

export function overInputLimit(input: string): boolean {
  return input.length > INPUT_LIMIT;
}

/** The form's starting values: the saved schedule, or the empty form when there is none. */
export function formFromSchedule(
  schedule: ScheduleResponse | null | undefined,
): ScheduleFormValues {
  if (!schedule) return EMPTY_FORM;
  return {
    frequency: schedule.frequency,
    dayOfWeek: schedule.dayOfWeek ?? EMPTY_FORM.dayOfWeek,
    dayOfMonth: schedule.dayOfMonth ?? EMPTY_FORM.dayOfMonth,
    time: schedule.time,
    timezone: schedule.timezone,
    input: schedule.input ?? '',
    acknowledgeCost: schedule.acknowledgeCost,
    active: schedule.status === 'active',
  };
}

/**
 * The PUT body: `dayOfWeek` only for weekly, `dayOfMonth` only for monthly, `input` only when typed. `answers` are
 * those of the workflow's input form and take the place of `input`.
 */
export function buildPayload(
  values: ScheduleFormValues,
  answers?: SetScheduleRequest['values'] | null,
): SetScheduleRequest {
  const input = values.input === '' ? {} : { input: values.input };
  return {
    frequency: values.frequency,
    ...(values.frequency === 'weekly' ? { dayOfWeek: values.dayOfWeek } : {}),
    ...(values.frequency === 'monthly' ? { dayOfMonth: values.dayOfMonth } : {}),
    time: values.time,
    timezone: values.timezone,
    active: values.active,
    ...(answers ? { values: answers } : input),
    acknowledgeCost: values.acknowledgeCost,
  };
}

/**
 * The zones offered: the browser's list plus UTC (which `Intl` leaves out), and the schedule's own
 * zone so a value saved earlier is never dropped from the select.
 * shortcut: an engine without `Intl.supportedValuesOf` gets only the default zone and UTC, upgrade
 * when a supported browser lacks it.
 */
export function timeZoneOptions(current: string): readonly string[] {
  const known =
    typeof Intl.supportedValuesOf === 'function'
      ? Intl.supportedValuesOf('timeZone')
      : [DEFAULT_TIMEZONE];
  const all = new Set([DEFAULT_TIMEZONE, ...known, 'UTC', current]);
  return [...all].sort((a, b) => a.localeCompare(b));
}

const LOCAL = /^(\d{4}-\d{2}-\d{2})T(\d{2}:\d{2})/;

/**
 * `nextRunLocal` is the next fire already in the schedule's own zone (`2026-11-17T08:00:00+07:00`):
 * read its wall-clock digits as they are, never through `Date`, which would convert to the browser zone.
 */
export function formatNextRun(nextRunLocal: string | null | undefined): string | null {
  const match = nextRunLocal ? LOCAL.exec(nextRunLocal) : null;
  return match ? `${match[1]} ${match[2]}` : (nextRunLocal ?? null);
}
