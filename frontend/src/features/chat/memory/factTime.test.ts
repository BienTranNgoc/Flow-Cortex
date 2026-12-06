import { formatFactTime } from './factTime';

const t = (key: string, options?: Record<string, unknown>) =>
  options?.count === undefined ? `[${key}]` : `[${key}] ${String(options.count)}`;

describe('formatFactTime', () => {
  const now = new Date(2026, 10, 27, 15, 0, 0);
  const at = (y: number, m: number, d: number, h = 10, min = 0, s = 0) =>
    new Date(y, m - 1, d, h, min, s).toISOString();

  it('reads just now under a minute, and for a time slightly ahead of the clock', () => {
    expect(formatFactTime(at(2026, 11, 27, 14, 59, 30), now, t)).toBe('[memory.time.justNow]');
    expect(formatFactTime(at(2026, 11, 27, 15, 0, 0), now, t)).toBe('[memory.time.justNow]');
    expect(formatFactTime(at(2026, 11, 27, 15, 5, 0), now, t)).toBe('[memory.time.justNow]');
  });

  it('counts whole minutes from one up to fifty-nine', () => {
    expect(formatFactTime(at(2026, 11, 27, 14, 59, 0), now, t)).toBe('[memory.time.minutes] 1');
    expect(formatFactTime(at(2026, 11, 27, 14, 15, 0), now, t)).toBe('[memory.time.minutes] 45');
    expect(formatFactTime(at(2026, 11, 27, 14, 0, 1), now, t)).toBe('[memory.time.minutes] 59');
  });

  it('counts whole hours later the same day', () => {
    expect(formatFactTime(at(2026, 11, 27, 14, 0, 0), now, t)).toBe('[memory.time.hours] 1');
    expect(formatFactTime(at(2026, 11, 27, 0, 0, 0), now, t)).toBe('[memory.time.hours] 15');
  });

  it('reads yesterday for the previous calendar day, however many hours ago', () => {
    expect(formatFactTime(at(2026, 11, 26, 23, 59), now, t)).toBe('[memory.time.yesterday]');
    expect(formatFactTime(at(2026, 11, 26, 0, 0), now, t)).toBe('[memory.time.yesterday]');
    expect(formatFactTime(at(2025, 12, 31, 12), new Date(2026, 0, 1, 8, 0), t)).toBe('[memory.time.yesterday]');
  });

  it('keeps counting minutes across midnight while under an hour', () => {
    expect(formatFactTime(at(2026, 11, 26, 23, 50), new Date(2026, 10, 27, 0, 10), t)).toBe(
      '[memory.time.minutes] 20',
    );
  });

  it('reads dd/mm/yyyy from two days back, in this year and in another', () => {
    expect(formatFactTime(at(2026, 11, 25, 23, 59), now, t)).toBe('25/11/2026');
    expect(formatFactTime(at(2026, 3, 1), now, t)).toBe('01/03/2026');
    expect(formatFactTime(at(2025, 12, 31), now, t)).toBe('31/12/2025');
  });
});
