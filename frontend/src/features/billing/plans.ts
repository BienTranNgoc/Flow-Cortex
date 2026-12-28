import type { PlanItem, PlanSale } from '@flow-cortex/api-client';
import { formatDateTime } from '../../lib/format';
import type { Locale } from '../../lib/i18n';

export const PLANS_PATH = '/billing/plans';

export const RUNNING_PLAN_KEY = ['billing', 'running-plan'] as const;

export const planUpgradePath = (planId: string) =>
  `${PLANS_PATH}/upgrade/${encodeURIComponent(planId)}`;

export const RENEW_PATH = '/billing/renew';

/** Whether the next period can be bought: its last days have begun. */
export function inRenewalWindow(plan: { readonly renewalOpensAt: string }, now: number): boolean {
  return now >= Date.parse(plan.renewalOpensAt);
}

/** An order for the next period is told apart by the end of its stored Vietnamese description. */
export function isNextPeriodOrder(description: string): boolean {
  return description.endsWith(', kỳ tiếp theo)');
}

/** Browser-storage key that keeps the sale strip of one campaign closed. */
export const saleStripClosedKey = (slug: string) => `flow-cortex:sale-strip-closed:${slug}`;

/** Vietnamese copy is the fallback wherever the English one is missing. */
export function localized(locale: string, vi: string, en: string | null): string;
export function localized(locale: string, vi: string | null, en: string | null): string | null;
export function localized(locale: string, vi: string | null, en: string | null) {
  return (locale === 'en' && en) || vi;
}

export function monthlyCycle(plan: PlanItem) {
  return plan.cycles.find((cycle) => cycle.billingCycle === 'monthly');
}

/** The running sale with the largest percent off, over every plan's monthly price. */
export function largestSale(plans: readonly PlanItem[]): PlanSale | null {
  let largest: PlanSale | null = null;
  for (const plan of plans) {
    const sale = monthlyCycle(plan)?.sale;
    if (sale && (!largest || sale.percent > largest.percent)) largest = sale;
  }
  return largest;
}

export function catalogueName(
  plans: readonly PlanItem[] | undefined,
  planId: string,
  locale: string,
): string | undefined {
  const plan = plans?.find((item) => item.id === planId);
  return plan && localized(locale, plan.name, plan.nameEn);
}

/**
 * Plans come in rank order. A running plan that is no longer offered has no place in it: every offered one
 * then counts as higher, and the server refuses the one that is not.
 */
export function isHigherPlan(
  plans: readonly PlanItem[],
  runningId: string,
  planId: string,
): boolean {
  const from = plans.findIndex((item) => item.id === runningId);
  return planId !== runningId && plans.findIndex((item) => item.id === planId) > from;
}

const VIETNAM_OFFSET_MS = 7 * 3_600_000;
const DAY_MS = 86_400_000;

/** The same day and time next month in Vietnam, or the last day of a shorter month. */
export function addVietnamMonth(at: number): number {
  const local = new Date(at + VIETNAM_OFFSET_MS);
  const year = local.getUTCFullYear();
  const month = local.getUTCMonth() + 1;
  const lastDay = new Date(Date.UTC(year, month + 1, 0)).getUTCDate();
  local.setUTCFullYear(year, month, Math.min(local.getUTCDate(), lastDay));
  return local.getTime() - VIETNAM_OFFSET_MS;
}

export function daysLeft(endsAt: string, now: number): number {
  return Math.max(0, Math.ceil((Date.parse(endsAt) - now) / DAY_MS));
}

/** A calendar day as Vietnam counts it. */
export function formatPlanDay(value: string | number, locale: Locale): string {
  const day: Intl.DateTimeFormatOptions =
    locale === 'en'
      ? { dateStyle: 'medium' }
      : { day: '2-digit', month: '2-digit', year: 'numeric' };
  return formatDateTime(new Date(value).toISOString(), locale, {
    ...day,
    timeZone: 'Asia/Ho_Chi_Minh',
  });
}
