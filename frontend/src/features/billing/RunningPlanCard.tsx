import type { RunningPlan } from '@flow-cortex/api-client';
import { forwardRef } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import type { Wallet } from '../credits/useBalance';
import type { PlanNotice } from './planNotices';
import { daysLeft, formatPlanDay, localized } from './plans';

/** The notices the member has to act on or has lost something by; the others only inform. */
const WARNINGS: ReadonlySet<PlanNotice['kind']> = new Set(['near', 'ended']);

/**
 * The member's plan: when it ends, what is left of the wallet and what is about to change. `plan` is null after a
 * period ended, when the member is on Free. The heading takes focus after a time skip.
 */
export const RunningPlanCard = forwardRef<
  HTMLHeadingElement,
  Readonly<{
    plan: RunningPlan | null;
    wallet: Wallet | undefined;
    notices: readonly PlanNotice[];
    freeName: string;
    renewPath: string;
  }>
>(function RunningPlanCard({ plan, wallet, notices, freeName, renewPath }, ref) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const credits = (value: number | undefined) =>
    value === undefined ? '—' : formatNumber(value, locale);
  const otherLeft = [
    'otherLeft',
    credits(wallet && wallet.balance - (wallet.planBalance ?? 0)),
  ] as const;
  const facts = plan
    ? ([
        [
          'ends',
          t('billing.plans.running.endsValue', {
            date: formatPlanDay(plan.endsAt, locale),
            count: daysLeft(plan.endsAt, Date.now()),
          }),
        ],
        ['planLeft', credits(wallet?.planBalance)],
        otherLeft,
      ] as const)
    : ([otherLeft] as const);

  return (
    <section className="page-card" aria-labelledby="plan-now-title">
      <h2 className="page-section__title" id="plan-now-title" ref={ref} tabIndex={-1}>
        {t('billing.plans.running.title')}
      </h2>
      <p className="plan-now__name">
        {plan
          ? t('billing.plans.planName', { name: localized(locale, plan.name, plan.nameEn) })
          : freeName}
      </p>
      <dl className="billing-facts">
        {facts.map(([key, value]) => (
          <div key={key} className="billing-facts__item">
            <dt>{t(`billing.plans.running.${key}`)}</dt>
            <dd>{value}</dd>
          </div>
        ))}
      </dl>
      {notices.map((notice) => (
        <div
          key={notice.kind}
          className={WARNINGS.has(notice.kind) ? 'refund-block__notice' : 'topup-test'}
        >
          {notice.title}
          {notice.lines.map((line) => (
            <p key={line}>{line}</p>
          ))}
        </div>
      ))}
      {notices.some((notice) => notice.kind === 'near') && (
        <div className="topup-actions">
          <Link to={renewPath} className="cortex-btn cortex-btn--primary">
            {t('billing.plans.notice.renew')}
          </Link>
        </div>
      )}
    </section>
  );
});
