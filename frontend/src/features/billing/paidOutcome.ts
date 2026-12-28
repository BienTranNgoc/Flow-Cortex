import type { OrderPlan, TopupOrderResponse } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import { formatNumber } from '../../lib/format';
import type { Locale } from '../../lib/i18n';
import { formatPlanDay, localized } from './plans';

export interface CreditArrival {
  readonly amount?: number;
  readonly balance?: number;
  readonly carriedOver?: number | null;
}

export interface PaidOutcome {
  /** False while the money is received but not yet turned into what was bought. */
  readonly done: boolean;
  readonly lines: readonly string[];
  readonly balance?: string;
}

/**
 * What a paid order gave; `credit` is undefined until the credits are in the wallet. A plan booked for the next
 * period adds none now, so of `credit` only the balance is read for it.
 */
export function paidOutcome(
  order: TopupOrderResponse,
  credit: CreditArrival | undefined,
  t: TFunction,
  locale: Locale,
): PaidOutcome {
  const plan: OrderPlan | null = order.plan ?? null;
  if (plan?.outcome === 'held') return { done: true, lines: [t('billing.plans.paid.held')] };
  if (plan?.outcome === 'scheduled' && plan.startsAt) {
    const booked = t('billing.plans.notice.scheduledBody', {
      name: localized(locale, plan.name, plan.nameEn),
      date: formatPlanDay(plan.startsAt, locale),
    });
    return {
      done: true,
      lines: [
        `${t('billing.plans.notice.scheduledTitle')}. ${booked}`,
        t('billing.plans.paid.later', { credits: formatNumber(order.credits, locale) }),
      ],
      ...(credit?.balance !== undefined && {
        balance: t('billing.plans.paid.balanceNow', {
          balance: formatNumber(credit.balance, locale),
        }),
      }),
    };
  }
  if (!credit || plan?.outcome === 'waiting') {
    const waiting = plan ? 'billing.plans.paid.processing' : 'billing.topup.paid.adding';
    return { done: false, lines: [t(waiting)] };
  }

  const lines: string[] = [];
  if (plan?.endsAt) {
    const date = formatPlanDay(plan.endsAt, locale);
    if (Date.parse(plan.endsAt) <= Date.parse(order.serverTime)) {
      lines.push(t('billing.plans.paid.ended', { date }));
    } else {
      const name = localized(locale, plan.name, plan.nameEn);
      lines.push(
        `${t('billing.plans.paid.active', { name })} ${t('billing.plans.paid.until', { date })}`,
      );
    }
  }
  lines.push(
    t('billing.topup.paid.added', {
      credits: formatNumber(credit.amount ?? order.credits, locale),
    }),
  );
  if (plan && credit.carriedOver) {
    lines.push(
      t('billing.plans.paid.carried', { credits: formatNumber(credit.carriedOver, locale) }),
    );
  }
  return {
    done: true,
    lines,
    balance: t('billing.topup.paid.balance', {
      balance: formatNumber(credit.balance ?? 0, locale),
    }),
  };
}
