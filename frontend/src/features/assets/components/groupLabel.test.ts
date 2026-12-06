import type { TFunction } from 'i18next';
import { groupLabel } from './groupLabel';

const t = ((key: string) => key) as unknown as TFunction;

describe('groupLabel day groups', () => {
  const originalTz = process.env.TZ;

  afterEach(() => {
    if (originalTz === undefined) delete process.env.TZ;
    else process.env.TZ = originalTz;
  });

  it.each(['America/Los_Angeles', 'UTC', 'Pacific/Auckland'])(
    'names the calendar day itself in %s',
    (zone) => {
      process.env.TZ = zone;
      expect(groupLabel('day:2026-03-15', undefined, 'en', t)).toBe('Mar 15, 2026');
    },
  );

  it('falls back to the title or the key text for a day that is not a date', () => {
    expect(groupLabel('day:2026-02-30', 'Odd', 'en', t)).toBe('Odd');
    expect(groupLabel('day:nonsense', undefined, 'en', t)).toBe('nonsense');
  });
});
