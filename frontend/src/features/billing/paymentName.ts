import type { PlanItem } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import { formatNumber } from '../../lib/format';
import { catalogueName, isNextPeriodOrder } from './plans';

/** A payment in the active language; the stored description where the catalogue no longer has it. */
export function paymentName(
  payment: {
    readonly planId: string | null;
    readonly description: string;
    readonly simulated: boolean;
    readonly credits: number | null;
  },
  plans: readonly PlanItem[] | undefined,
  t: TFunction,
  locale: string,
): string {
  if (payment.planId) {
    const name = catalogueName(plans, payment.planId, locale);
    const key = isNextPeriodOrder(payment.description)
      ? 'billing.plans.orderNameNext'
      : 'billing.plans.orderName';
    return name ? t(key, { name }) : payment.description;
  }
  return locale === 'en' && payment.simulated && payment.credits != null
    ? t('billing.topup.orderName', { credits: formatNumber(payment.credits, locale) })
    : payment.description;
}
