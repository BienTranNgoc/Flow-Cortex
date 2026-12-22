import type { Locale } from '@flow-cortex/i18n';
import { formatDateTime, formatNumber } from '../../lib/format';

const UNITS = ['B', 'KB', 'MB', 'GB', 'TB'] as const;

/** A size in binary units with at most one decimal, e.g. `1.5 MB`. */
export function formatBytes(bytes: number, locale: Locale): string {
  let value = bytes;
  let unit = 0;
  while (unit < UNITS.length - 1 && Math.round(value * 10) / 10 >= 1024) {
    value /= 1024;
    unit += 1;
  }
  return `${formatNumber(value, locale, { maximumFractionDigits: unit === 0 ? 0 : 1 })} ${UNITS[unit]}`;
}

export function formatDay(value: string, locale: Locale): string {
  return formatDateTime(value, locale, { dateStyle: 'medium' });
}

/**
 * A `YYYY-MM-DD` calendar day formatted as that same day in every time zone, or null when the text
 * is not a real date. The parts build a local date, so no UTC shift moves it a day back.
 */
export function formatCalendarDay(day: string, locale: Locale): string | null {
  const parts = /^(\d{4})-(\d{2})-(\d{2})$/.exec(day);
  if (!parts) return null;
  const [year, month, date] = [Number(parts[1]), Number(parts[2]), Number(parts[3])];
  const local = new Date(year, month - 1, date);
  if (local.getFullYear() !== year || local.getMonth() !== month - 1 || local.getDate() !== date) {
    return null;
  }
  return formatDateTime(local, locale, { dateStyle: 'medium' });
}

export function formatWhen(value: string, locale: Locale): string {
  return formatDateTime(value, locale, { dateStyle: 'medium', timeStyle: 'short' });
}
