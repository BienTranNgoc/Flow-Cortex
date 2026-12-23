import type { RunningPlan } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { useBalance } from '../credits/useBalance';
import { daysLeft, formatPlanDay, localized } from './plans';

/** The plan the member pays for: when it ends and what is left of the wallet. */
export function RunningPlanCard({ plan }: Readonly<{ plan: RunningPlan }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const wallet = useBalance();
  const credits = (value: number | undefined) =>
    value === undefined ? '—' : formatNumber(value, locale);
  const facts = [
    [
      'ends',
      t('billing.plans.running.endsValue', {
        date: formatPlanDay(plan.endsAt, locale),
        days: daysLeft(plan.endsAt, Date.now()),
      }),
    ],
    ['planLeft', credits(wallet?.planBalance)],
    ['otherLeft', credits(wallet && wallet.balance - (wallet.planBalance ?? 0))],
  ] as const;

  return (
    <section className="page-card plan-now" aria-labelledby="plan-now-title">
      <h2 className="page-section__title" id="plan-now-title">
        {t('billing.plans.running.title')}
      </h2>
      <p className="plan-now__name">
        {t('billing.plans.planName', { name: localized(locale, plan.name, plan.nameEn) })}
      </p>
      <dl className="billing-facts">
        {facts.map(([key, value]) => (
          <div key={key} className="billing-facts__item">
            <dt>{t(`billing.plans.running.${key}`)}</dt>
            <dd>{value}</dd>
          </div>
        ))}
      </dl>
    </section>
  );
}
