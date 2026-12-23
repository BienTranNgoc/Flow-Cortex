import { formatNumber } from '../../lib/format';
import type { Locale } from '../../lib/i18n';

const MILLION = 1_000_000;
const BILLION = 1_000_000_000;

/** "1,000" in English, "1.000" in Vietnamese — credit amounts read the same everywhere in the app. */
export function formatCredits(amount: number, locale: Locale): string {
  return formatNumber(amount, locale);
}

/** What an entry did to the balance: "+1,000" or "-30". */
export function formatSignedCredits(amount: number, locale: Locale): string {
  return formatNumber(amount, locale, { signDisplay: 'exceptZero' });
}

function formatTruncated(abs: number, scale: number, locale: Locale): string {
  const truncated = Math.floor(abs / (scale / 100)) / 100;
  return new Intl.NumberFormat(locale === 'vi' ? 'vi-VN' : 'en-US', {
    minimumFractionDigits: 0,
    maximumFractionDigits: 2,
  }).format(truncated);
}

/**
 * Compact display for tight surfaces such as the topbar wallet badge.
 * Values below 1,000,000 stay exact; larger values truncate down to 2 decimals so balances never round up.
 */
export function formatCompactCredits(amount: number, locale: Locale): string {
  const abs = Math.abs(amount);
  if (abs < MILLION) return formatNumber(amount, locale);

  const sign = amount < 0 ? '-' : '';
  if (abs >= BILLION) {
    const unit = locale === 'vi' ? ' tỷ' : 'B';
    return `${sign}${formatTruncated(abs, BILLION, locale)}${unit}`;
  }
  const unit = locale === 'vi' ? ' Tr' : 'M';
  return `${sign}${formatTruncated(abs, MILLION, locale)}${unit}`;
}
