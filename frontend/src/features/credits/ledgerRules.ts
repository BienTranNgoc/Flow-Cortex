import { ListCreditLedgerType, type ListCreditLedgerParams } from '@flow-cortex/api-client';

export const LEDGER_TYPES: readonly ListCreditLedgerType[] = Object.values(ListCreditLedgerType);

/** What the filter bar holds; `from` and `to` are the `YYYY-MM-DD` values of the date inputs, '' for none. */
export interface LedgerFilters {
  readonly type: ListCreditLedgerType | '';
  readonly from: string;
  readonly to: string;
}

export const NO_FILTERS: LedgerFilters = { type: '', from: '', to: '' };

const DAY_MS = 86_400_000;

/** 00:00 of a Ho Chi Minh City day (no daylight saving), or undefined for no day. */
function dayStart(day: string): number | undefined {
  const at = day === '' ? Number.NaN : Date.parse(`${day}T00:00:00+07:00`);
  return Number.isNaN(at) ? undefined : at;
}

/** The list parameters: `from` is the start of its day, `to` the start of the day after. */
export function ledgerParams(filters: LedgerFilters): ListCreditLedgerParams {
  const from = dayStart(filters.from);
  const to = dayStart(filters.to);
  return {
    ...(filters.type ? { type: filters.type } : {}),
    ...(from === undefined ? {} : { from: new Date(from).toISOString() }),
    ...(to === undefined ? {} : { to: new Date(to + DAY_MS).toISOString() }),
  };
}

/** The last day lies before the first one, which the server refuses. */
export function isReversed(filters: LedgerFilters): boolean {
  const from = dayStart(filters.from);
  const to = dayStart(filters.to);
  return from !== undefined && to !== undefined && to < from;
}

export function isFiltered(filters: LedgerFilters): boolean {
  return filters.type !== '' || filters.from !== '' || filters.to !== '';
}
