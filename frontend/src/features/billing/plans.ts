import type { PlanItem, PlanSale } from '@flow-cortex/api-client';

export const PLANS_PATH = '/billing/plans';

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
