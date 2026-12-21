import { describe, expect, it } from 'vitest';
import { formatCompactCredits, formatCredits } from './formatCredits';

describe('formatCredits', () => {
  it('formats exact numbers by locale', () => {
    expect(formatCredits(1_000, 'vi')).toBe('1.000');
    expect(formatCredits(1_000, 'en')).toBe('1,000');
  });
});

describe('formatCompactCredits', () => {
  it('keeps values below 1,000,000 exact', () => {
    expect(formatCompactCredits(0, 'vi')).toBe('0');
    expect(formatCompactCredits(150, 'en')).toBe('150');
    expect(formatCompactCredits(1_000, 'vi')).toBe('1.000');
    expect(formatCompactCredits(999_999, 'vi')).toBe('999.999');
    expect(formatCompactCredits(999_999, 'en')).toBe('999,999');
  });

  it('truncates millions without rounding up or IEEE-754 drift', () => {
    expect(formatCompactCredits(1_000_000, 'vi')).toBe('1 Tr');
    expect(formatCompactCredits(1_000_000, 'en')).toBe('1M');
    expect(formatCompactCredits(1_140_000, 'vi')).toBe('1,14 Tr');
    expect(formatCompactCredits(1_150_000, 'vi')).toBe('1,15 Tr');
    expect(formatCompactCredits(1_150_000, 'en')).toBe('1.15M');
    expect(formatCompactCredits(1_250_000, 'vi')).toBe('1,25 Tr');
    expect(formatCompactCredits(1_250_000, 'en')).toBe('1.25M');
    expect(formatCompactCredits(1_999_999, 'vi')).toBe('1,99 Tr');
    expect(formatCompactCredits(1_999_999, 'en')).toBe('1.99M');
    expect(formatCompactCredits(2_300_000, 'en')).toBe('2.3M');
  });

  it('truncates billions without rounding up or IEEE-754 drift', () => {
    expect(formatCompactCredits(1_150_000_000, 'vi')).toBe('1,15 tỷ');
    expect(formatCompactCredits(1_150_000_000, 'en')).toBe('1.15B');
    expect(formatCompactCredits(9_999_979_754, 'vi')).toBe('9,99 tỷ');
    expect(formatCompactCredits(9_999_979_754, 'en')).toBe('9.99B');
  });
});
