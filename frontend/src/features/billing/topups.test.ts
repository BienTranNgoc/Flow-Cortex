import { bestValueId, formatClock, remainingMs, safeReturnPath, withReturn } from './topups';

describe('safeReturnPath', () => {
  it.each(['/workflows/w1', '/chat/c1?x=1', '/'])('accepts the app path %s', (path) => {
    expect(safeReturnPath(path)).toBe(path);
  });

  it.each([
    null,
    '',
    'workflows',
    'https://evil.example',
    '//evil.example',
    '/\\evil.example',
    '/\t/evil.example',
    'javascript:alert(1)',
  ])('ignores the foreign address %j', (path) => {
    expect(safeReturnPath(path)).toBeNull();
  });

  it('carries an accepted path on a link and drops a refused one', () => {
    expect(withReturn('/billing/topups/o1', '/workflows/w1?a=b')).toBe(
      '/billing/topups/o1?returnTo=%2Fworkflows%2Fw1%3Fa%3Db',
    );
    expect(withReturn('/billing/topups', null)).toBe('/billing/topups');
  });
});

describe('bestValueId', () => {
  const pack = (id: string, priceVnd: number, credits: number) => ({ id, priceVnd, credits });

  it('gives a tie to the larger package', () => {
    const packs = [pack('a', 60000, 10000), pack('c', 600000, 100000), pack('b', 300000, 50000)];
    expect(bestValueId(packs)).toBe('c');
  });

  it('picks the lowest price per credit', () => {
    const packs = [pack('a', 50000, 10000), pack('b', 300000, 50000), pack('c', 700000, 100000)];
    expect(bestValueId(packs)).toBe('a');
  });

  it('marks nothing in an empty catalogue', () => {
    expect(bestValueId([])).toBeNull();
  });
});

describe('countdown', () => {
  const order = { serverTime: '2026-12-23T10:00:00Z', expiresAt: '2026-12-23T10:15:00Z' };

  it('counts from the server times and the time passed since the answer arrived', () => {
    expect(remainingMs(order, 5_000, 5_000)).toBe(900_000);
    expect(remainingMs(order, 5_000, 65_000)).toBe(840_000);
    expect(remainingMs(order, 0, 2_000_000)).toBe(0);
  });

  it('shows minutes and seconds, rounding a started second up', () => {
    expect(formatClock(900_000)).toBe('15:00');
    expect(formatClock(61_200)).toBe('01:02');
    expect(formatClock(0)).toBe('00:00');
  });
});
