import type { PlanItem, RunningPlan } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { Link, Navigate, useParams, useSearchParams } from 'react-router-dom';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { useFeaturesQuery } from '../../app/useFeatures';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { useBalance } from '../credits/useBalance';
import {
  addVietnamMonth,
  formatPlanDay,
  isHigherPlan,
  localized,
  monthlyCycle,
  PLANS_PATH,
} from './plans';
import { TopupOpenDialog } from './TopupOpenDialog';
import { safeReturnPath, withReturn } from './topups';
import { useOpenTopup } from './useOpenTopup';
import { usePlans } from './usePlans';
import { useRunningPlan } from './useRunningPlan';
import { useTopupsAvailable } from './useTopups';
import './billing.css';
import './shop.css';
import './topups.css';

/** What an upgrade costs and gives; anyone it does not apply to goes back to the plans. */
export function UpgradePlanPage() {
  const { planId = '' } = useParams();
  const [params] = useSearchParams();
  const returnTo = safeReturnPath(params.get('returnTo'));
  const features = useFeaturesQuery();
  const available = useTopupsAvailable();
  const plans = usePlans();
  const running = useRunningPlan();
  const opener = useOpenTopup(returnTo);

  if (features.isPending || (available && (plans.isPending || running.isPending))) {
    return (
      <div className="billing-page billing-detail" aria-busy="true">
        <Skeleton shape="card" />
      </div>
    );
  }
  const current: RunningPlan | null = running.data?.plan ?? null;
  const plan = plans.data?.find((item) => item.id === planId);
  // No upgrade starts while a next plan waits, nor to a plan that is not higher.
  const blocked =
    current !== null &&
    plan !== undefined &&
    (Boolean(running.data?.next) || !isHigherPlan(plans.data ?? [], current.planId, plan.id));
  if (
    !available ||
    !current ||
    !plan ||
    !monthlyCycle(plan) ||
    // A refusal the member has just been given stays on screen.
    (blocked && !opener.failure)
  ) {
    return <Navigate to={withReturn(PLANS_PATH, returnTo)} replace />;
  }
  return <Confirmation current={current} plan={plan} returnTo={returnTo} opener={opener} />;
}

function Confirmation({
  current,
  plan,
  returnTo,
  opener,
}: Readonly<{
  current: RunningPlan;
  plan: PlanItem;
  returnTo: string | null;
  opener: ReturnType<typeof useOpenTopup>;
}>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const wallet = useBalance();
  const back = withReturn(PLANS_PATH, returnTo);
  const cycle = monthlyCycle(plan)!;

  const price = cycle.sale?.priceVnd ?? cycle.priceVnd;
  const number = (value: number) => formatNumber(value, locale);
  const old = localized(locale, current.name, current.nameEn);
  const name = localized(locale, plan.name, plan.nameEn);
  const credits = cycle.includedCreditsPerMonth;
  const carry = wallet && Math.min(wallet.planBalance ?? 0, credits);
  const now = Date.now();
  const busy = opener.busyId === plan.id;
  const failure =
    opener.failure &&
    (opener.failure.kind === 'off'
      ? t('billing.topup.off')
      : (opener.failure.detail ?? t('billing.topup.openError')));
  const facts = [
    ['from', t('billing.plans.confirm.from'), t('billing.plans.planName', { name: old })],
    ['to', t('billing.plans.confirm.to'), t('billing.plans.planName', { name })],
    [
      'cost',
      t('billing.plans.confirm.cost', { name }),
      <strong key="price">{t('billing.amount', { amount: number(price) })}</strong>,
    ],
    [
      'period',
      t('billing.plans.confirm.period'),
      t('billing.plans.confirm.periodValue', {
        from: formatPlanDay(now, locale),
        to: formatPlanDay(addVietnamMonth(now), locale),
      }),
    ],
    ['credits', t('billing.plans.confirm.credits'), number(credits)],
    ['carry', t('billing.plans.confirm.carry'), carry === undefined ? '—' : `+${number(carry)}`],
    [
      'sum',
      t('billing.plans.confirm.sum'),
      <strong key="sum">{carry === undefined ? '—' : number(credits + carry)}</strong>,
    ],
  ] as const;

  return (
    <div className="billing-page billing-detail">
      <Link to={back} className="action-link billing-detail__back">
        {t('billing.plans.confirm.toPlans')}
      </Link>
      <PageHeading
        title={t('billing.plans.confirm.title')}
        actions={<span className="status-pill status-pill--draft">{t('billing.topup.test')}</span>}
      />
      <section className="page-card confirm-card">
        <dl className="billing-facts">
          {facts.map(([key, label, value]) => (
            <div key={key} className="billing-facts__item">
              <dt>{label}</dt>
              <dd>{value}</dd>
            </div>
          ))}
        </dl>
        <ul>
          <li>{t('billing.plans.confirm.fullPrice', { name: old })}</li>
          <li>{t('billing.plans.confirm.newPeriod', { name: old })}</li>
          <li>{t('billing.plans.confirm.carryRule', { credits: number(credits) })}</li>
          <li>{t('billing.plans.confirm.boughtStay')}</li>
        </ul>
        {failure && (
          <p role="alert" className="form-error">
            {failure}
          </p>
        )}
        <div className="topup-actions">
          <button
            type="button"
            className="cortex-btn cortex-btn--primary"
            aria-busy={busy}
            onClick={() => opener.openPlan(plan.id)}
          >
            {busy
              ? t('billing.topup.creating')
              : t('billing.plans.confirm.pay', { amount: number(price) })}
          </button>
          <Link to={back} className="cortex-btn cortex-btn--secondary">
            {t('billing.plans.confirm.back')}
          </Link>
        </div>
      </section>
      <TopupOpenDialog opener={opener} />
    </div>
  );
}
