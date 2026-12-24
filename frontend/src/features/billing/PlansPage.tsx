import type { PlanItem, RunningPlan } from '@flow-cortex/api-client';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { useFeaturesQuery } from '../../app/useFeatures';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { BillingHubHeader } from './BillingHubHeader';
import { LowerPlanDialog } from './LowerPlanDialog';
import { NotOpenButton } from './NotOpenButton';
import { isHigherPlan, localized, monthlyCycle, planUpgradePath } from './plans';
import { RunningPlanCard } from './RunningPlanCard';
import { TickIcon, TierIcon } from './ShopIcons';
import { TopupOpenDialog } from './TopupOpenDialog';
import { safeReturnPath, withReturn } from './topups';
import { useOpenTopup } from './useOpenTopup';
import { usePlans } from './usePlans';
import { useRunningPlan } from './useRunningPlan';
import { useTopupsAvailable } from './useTopups';
import './billing.css';
import './shop.css';
import './topups.css';

/** The plan the popular one is compared with for the price of a credit. */
const COMPARED_PLAN_ID = 'basic';

/** The monthly plans: the running one, and buying or upgrading a paid one. Prices show while payment is off too. */
export function PlansPage() {
  const features = useFeaturesQuery();
  const available = useTopupsAvailable();

  return (
    <div className="billing-page">
      <BillingHubHeader />
      {features.isPending ? <Loading /> : <Catalogue available={available} />}
    </div>
  );
}

function Loading() {
  const { t } = useTranslation();
  return (
    <div
      className="shop-grid shop-grid--plans"
      role="status"
      aria-label={t('billing.plans.loading')}
    >
      <Skeleton shape="card" count={4} />
    </div>
  );
}

function BackLink() {
  const { t } = useTranslation();
  return (
    <Link to="/workflows" className="action-link">
      {t('billing.topup.toWorkflow')}
    </Link>
  );
}

function Catalogue({ available }: Readonly<{ available: boolean }>) {
  const { t } = useTranslation();
  const plans = usePlans();
  const running = useRunningPlan();
  const [params] = useSearchParams();
  const returnTo = safeReturnPath(params.get('returnTo'));
  const navigate = useNavigate();
  const opener = useOpenTopup(returnTo);
  const [lowerEndsAt, setLowerEndsAt] = useState<string | null>(null);

  if (plans.isPending || (available && running.isPending)) return <Loading />;
  // A failed re-read keeps the plans already on screen.
  if (!plans.data) {
    return (
      <StatusBlock
        kind="error"
        message={t('billing.plans.loadError')}
        action={{ label: t('billing.history.retry'), onClick: () => void plans.refetch() }}
      />
    );
  }
  if (plans.data.length === 0) {
    return (
      <div className="status-block status-block--empty">
        <p className="status-block__message">{t('billing.plans.empty')}</p>
        <BackLink />
      </div>
    );
  }
  const all = plans.data;
  const compared = all.find((plan) => plan.id === COMPARED_PLAN_ID);
  const off = !available || opener.failure?.kind === 'off';
  const current: RunningPlan | null = running.data?.plan ?? null;
  const shown = current ? all.filter((plan) => (monthlyCycle(plan)?.priceVnd ?? 0) > 0) : all;

  // Nothing can be bought until the running plan is known.
  const actionFor = (plan: PlanItem): PlanAction => {
    if (current?.planId === plan.id) return { kind: 'inUse' };
    if ((monthlyCycle(plan)?.priceVnd ?? 0) === 0) {
      return running.data ? { kind: 'inUse' } : { kind: 'none' };
    }
    if (off) return { kind: 'notOpen' };
    if (!running.data) return { kind: 'none' };
    let press = () => opener.openPlan(plan.id);
    if (current) {
      press = isHigherPlan(all, current.planId, plan.id)
        ? () => navigate(withReturn(planUpgradePath(plan.id), returnTo))
        : () => setLowerEndsAt(current.endsAt);
    }
    const lower = current !== null && !isHigherPlan(all, current.planId, plan.id);
    return { kind: 'buy', press, lower, busy: opener.busyId === plan.id };
  };

  return (
    <>
      {current && <RunningPlanCard plan={current} />}
      {available && !running.data && (
        <div className="topup-block">
          <StatusBlock
            kind="error"
            message={t('billing.plans.running.loadError')}
            action={{ label: t('billing.history.retry'), onClick: () => void running.refetch() }}
          />
        </div>
      )}
      <div className="shop-head">
        <h2>{t('billing.plans.heading')}</h2>
        <p>{t('billing.plans.subheading')}</p>
      </div>
      {off ? (
        <div className="status-block status-block--empty topup-block">
          <p className="status-block__message">{t('billing.plans.paymentOff')}</p>
          <BackLink />
        </div>
      ) : (
        <p className="topup-test">{t('billing.topup.testBanner')}</p>
      )}
      {opener.failure?.kind === 'error' && (
        <p role="alert" className="form-error topup-block">
          {opener.failure.detail ?? t('billing.topup.openError')}
        </p>
      )}
      <ul className="shop-grid shop-grid--plans" data-cards={shown.length}>
        {shown.map((plan) => (
          <PlanCard
            key={plan.id}
            plan={plan}
            step={all.indexOf(plan) + 1}
            steps={all.length}
            compared={compared}
            action={actionFor(plan)}
          />
        ))}
      </ul>
      <p className="shop-trust">{t('billing.plans.trust')}</p>
      <LowerPlanDialog endsAt={lowerEndsAt} onClose={() => setLowerEndsAt(null)} />
      <TopupOpenDialog opener={opener} />
    </>
  );
}

type PlanAction =
  | { readonly kind: 'inUse' }
  | { readonly kind: 'none' }
  | { readonly kind: 'notOpen' }
  | {
      readonly kind: 'buy';
      readonly press: () => void;
      readonly lower: boolean;
      readonly busy: boolean;
    };

/** Cheaper per credit at the prices shown, compared without dividing. */
function cheaperPerCredit(plan: PlanItem, other: PlanItem): boolean {
  const mine = monthlyCycle(plan);
  const theirs = monthlyCycle(other);
  if (!mine || !theirs) return false;
  const price = mine.sale?.priceVnd ?? mine.priceVnd;
  const otherPrice = theirs.sale?.priceVnd ?? theirs.priceVnd;
  return price * theirs.includedCreditsPerMonth < otherPrice * mine.includedCreditsPerMonth;
}

function PlanCard({
  plan,
  step,
  steps,
  compared,
  action,
}: Readonly<{
  plan: PlanItem;
  step: number;
  steps: number;
  compared: PlanItem | undefined;
  action: PlanAction;
}>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const cycle = monthlyCycle(plan);
  if (!cycle) return null;

  const paid = cycle.priceVnd > 0;
  const { sale } = cycle;
  const name = localized(locale, plan.name, plan.nameEn);
  const campaign = sale && localized(locale, sale.campaign.name, sale.campaign.nameEn);
  const { vi, en } = plan.marketingFeatures;
  const features = locale === 'en' && en.length > 0 ? en : vi;
  const amount = (value: number) => t('billing.amount', { amount: formatNumber(value, locale) });
  const cheaper =
    plan.isPopular && compared && compared.id !== plan.id && cheaperPerCredit(plan, compared)
      ? compared
      : undefined;

  return (
    <li className="shop-card" data-popular={plan.isPopular || undefined}>
      {plan.isPopular && <span className="shop-card__badge">{t('billing.plans.popular')}</span>}
      <div className="shop-card__top">
        <span className="shop-card__icon" aria-hidden="true">
          <TierIcon step={step} steps={steps} />
        </span>
        {sale && <span className="shop-sale">{campaign}</span>}
      </div>
      <h3 className="shop-card__name">{paid ? t('billing.plans.planName', { name }) : name}</h3>
      <p className="shop-card__text">{localized(locale, plan.taglineVi, plan.taglineEn)}</p>
      <div>
        <p className="shop-card__was">
          {sale && (
            <>
              <span className="visually-hidden">
                {t('billing.plans.was', { amount: amount(cycle.priceVnd) })}
              </span>
              <s aria-hidden="true">{amount(cycle.priceVnd)}</s>
              <span
                className="shop-sale"
                role="img"
                aria-label={t('billing.plans.percentOff', { percent: sale.percent, campaign })}
              >
                -{sale.percent}%
              </span>
            </>
          )}
        </p>
        <p className="shop-card__price">{amount(sale?.priceVnd ?? cycle.priceVnd)}</p>
        {paid && (
          <p className="shop-card__unit shop-card__unit--lines">{t('billing.plans.unit')}</p>
        )}
      </div>
      <div>
        {paid && (
          <p className="shop-card__check">
            <TickIcon />
            <span>
              {t('billing.plans.perMonth', {
                credits: formatNumber(cycle.includedCreditsPerMonth, locale),
              })}
            </span>
          </p>
        )}
        {cheaper && (
          <p className="shop-card__check">
            <TickIcon />
            <span>
              {t('billing.plans.cheaper', {
                name: localized(locale, cheaper.name, cheaper.nameEn),
              })}
            </span>
          </p>
        )}
      </div>
      <ul className="shop-card__features">
        {features.map((feature) => (
          <li key={feature}>
            <TickIcon />
            <span>{feature}</span>
          </li>
        ))}
      </ul>
      {action.kind === 'inUse' && (
        <button type="button" className="cortex-btn cortex-btn--secondary" disabled>
          {t('billing.plans.current')}
        </button>
      )}
      {action.kind === 'none' && <span />}
      {action.kind === 'notOpen' && <NotOpenButton name={name} />}
      {action.kind === 'buy' && (
        <button
          type="button"
          className={`cortex-btn cortex-btn--${plan.isPopular && !action.lower ? 'primary' : 'secondary'}`}
          aria-busy={action.busy}
          aria-label={action.lower ? t('billing.plans.chooseNamed', { name }) : undefined}
          onClick={action.press}
        >
          {action.lower && t('billing.plans.choose')}
          {!action.lower && action.busy && t('billing.topup.creating')}
          {!action.lower && !action.busy && t('billing.plans.upgradeTo', { name })}
        </button>
      )}
    </li>
  );
}
