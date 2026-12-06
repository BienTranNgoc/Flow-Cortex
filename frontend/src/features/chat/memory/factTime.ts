import type { Translate } from '../history/sessionTime';

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;

const pad = (value: number) => String(value).padStart(2, '0');

function sameDay(a: Date, b: Date): boolean {
  return a.getFullYear() === b.getFullYear() && a.getMonth() === b.getMonth() && a.getDate() === b.getDate();
}

/**
 * Fact age in the device time zone: just now (also slightly ahead of this clock), minutes, hours the
 * same day, yesterday, then dd/mm/yyyy. `t` is the chat-namespace translator for `memory.time.*`.
 */
export function formatFactTime(iso: string, now: Date, t: Translate): string {
  const at = new Date(iso);
  const elapsed = now.getTime() - at.getTime();
  if (elapsed < MINUTE) return t('memory.time.justNow');
  if (elapsed < HOUR) return t('memory.time.minutes', { count: Math.floor(elapsed / MINUTE) });
  if (sameDay(at, now)) return t('memory.time.hours', { count: Math.floor(elapsed / HOUR) });
  const yesterday = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1);
  if (sameDay(at, yesterday)) return t('memory.time.yesterday');
  return `${pad(at.getDate())}/${pad(at.getMonth() + 1)}/${at.getFullYear()}`;
}
