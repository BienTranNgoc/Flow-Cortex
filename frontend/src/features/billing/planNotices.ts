import {
  authHeaders,
  getTopupCredit,
  unwrap,
  type RunningPlanResponse,
} from '@flow-cortex/api-client';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import type { Wallet } from '../credits/useBalance';
import { daysLeft, formatPlanDay, inRenewalWindow, localized } from './plans';
import { topupCreditKey } from './useTopups';

/** How long a period that was bought in advance is announced as new. */
const STARTED_NOTICE_MS = 7 * 86_400_000;

export interface PlanNotice {
  readonly kind: 'near' | 'scheduled' | 'ended' | 'started';
  readonly title: string;
  readonly lines: readonly string[];
}

/** What the plans page says about the end, the start or the next period of the member's plan. */
export function usePlanNotices(
  answer: RunningPlanResponse | undefined,
  wallet: Wallet | undefined,
): readonly PlanNotice[] {
  const { t } = useTranslation();
  const locale = activeLocale();
  const plan = answer?.plan ?? null;
  const next = answer?.next ?? null;
  const ended = answer?.ended ?? null;
  const now = Date.now();
  const started =
    plan?.boughtAhead === true && now < Date.parse(plan.startedAt) + STARTED_NOTICE_MS;
  const paymentId = plan?.paymentId ?? '';
  const credit = useQuery({
    queryKey: topupCreditKey(paymentId),
    queryFn: () => unwrap(getTopupCredit(paymentId, authHeaders())),
    enabled: started && paymentId !== '',
  }).data;

  const number = (value: number) => formatNumber(value, locale);
  const name = (of: { name: string; nameEn: string }) => localized(locale, of.name, of.nameEn);
  const notices: PlanNotice[] = [];

  if (ended && !plan) {
    const expiry = wallet?.lastPlanExpiry;
    const lines: string[] = [];
    if (expiry && expiry.periodId === ended.periodId) {
      lines.push(t('billing.plans.notice.endedExpired', { credits: number(expiry.amount) }));
    }
    if (wallet) {
      const kept = wallet.balance - (wallet.planBalance ?? 0);
      lines.push(t('billing.plans.notice.endedKept', { credits: number(kept) }));
    }
    notices.push({
      kind: 'ended',
      title: t('billing.plans.notice.endedTitle', {
        name: name(ended),
        date: formatPlanDay(ended.endedAt, locale),
      }),
      lines,
    });
  }
  if (plan && started) {
    const lines: string[] = [];
    if (credit?.credited && credit.amount != null) {
      lines.push(t('billing.topup.paid.added', { credits: number(credit.amount) }));
      if (credit.expired) {
        lines.push(t('billing.plans.notice.startExpired', { credits: number(credit.expired) }));
      }
    }
    notices.push({
      kind: 'started',
      title: t('billing.plans.notice.startTitle', { name: name(plan) }),
      lines,
    });
  }
  if (plan && next) {
    notices.push({
      kind: 'scheduled',
      title: t('billing.plans.notice.scheduledTitle'),
      lines: [
        t('billing.plans.notice.scheduledBody', {
          name: name(next),
          date: formatPlanDay(next.startsAt, locale),
        }),
      ],
    });
  }
  if (plan && !next && inRenewalWindow(plan, now)) {
    const date = formatPlanDay(plan.endsAt, locale);
    notices.push({
      kind: 'near',
      title: t('billing.plans.notice.near', {
        name: name(plan),
        count: daysLeft(plan.endsAt, now),
        date,
      }),
      lines: [t('billing.plans.notice.nearNext', { date })],
    });
  }
  return notices;
}
