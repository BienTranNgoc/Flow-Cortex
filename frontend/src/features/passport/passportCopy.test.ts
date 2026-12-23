import { formatDuration, formatExportedAt } from './passportCopy';

describe('formatExportedAt', () => {
  it.each([
    ['2026-12-23T12:42:00Z', '19:42, 23/12/2026'],
    ['2026-12-31T17:05:09.123456Z', '00:05, 01/01/2027'],
  ])('shows %s in Vietnam time as %s', (instant, shown) => {
    expect(formatExportedAt(instant)).toBe(shown);
  });
});

describe('formatDuration', () => {
  it.each([
    [24338, '0:24'],
    [59960, '0:59'],
    [60000, '1:00'],
  ])('shows %i ms as %s', (ms, shown) => {
    expect(formatDuration(ms)).toBe(shown);
  });
});
