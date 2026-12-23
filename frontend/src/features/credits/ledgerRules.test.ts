import { formatSignedCredits } from './formatCredits';
import { isFiltered, isReversed, ledgerParams, NO_FILTERS } from './ledgerRules';

describe('ledgerRules', () => {
  it('sends whole Ho Chi Minh City days and leaves empty filters out', () => {
    expect(ledgerParams(NO_FILTERS)).toEqual({});
    expect(ledgerParams({ type: 'REFUND', from: '2026-12-01', to: '2026-12-31' })).toEqual({
      type: 'REFUND',
      from: '2026-11-30T17:00:00.000Z',
      to: '2026-12-31T17:00:00.000Z',
    });
  });

  it('accepts one day and refuses a period that ends before it starts', () => {
    expect(isReversed({ type: '', from: '2026-12-02', to: '2026-12-02' })).toBe(false);
    expect(isReversed({ type: '', from: '2026-12-02', to: '2026-12-01' })).toBe(true);
    expect(isReversed({ type: '', from: '2026-12-02', to: '' })).toBe(false);
  });

  it('counts any chosen filter', () => {
    expect(isFiltered(NO_FILTERS)).toBe(false);
    expect(isFiltered({ ...NO_FILTERS, type: 'GIFT' })).toBe(true);
    expect(isFiltered({ ...NO_FILTERS, to: '2026-12-01' })).toBe(true);
  });

  it('writes the sign of every amount', () => {
    expect(formatSignedCredits(1000, 'en')).toBe('+1,000');
    expect(formatSignedCredits(-1000, 'vi')).toBe('-1.000');
  });
});
