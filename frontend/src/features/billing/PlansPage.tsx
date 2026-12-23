import type { PlanItem } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { useFeaturesQuery } from '../../app/useFeatures';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { BillingHubHeader } from './BillingHubHeader';
import { localized, monthlyCycle } from './plans';
import { TickIcon, TierIcon } from './ShopIcons';
import { TOPUP_ENTRY_PATH } from './topups';
import { usePlans } from './usePlans';
import { useTopupsAvailable } from './useTopups';
import './billing.css';
import './shop.css';

/** The plan the popular one is compared with for the price of a credit. */
const COMPARED_PLAN_ID = 'basic';

/** The monthly plans, for reading only: none of them can be bought yet. */
export function PlansPage() {
  const { t } = useTranslation();
  const features = useFeaturesQuery();
  const available = useTopupsAvailable();

  return (
    <div className="billing-page">
      <BillingHubHeader />
      {features.isPending && <Loading />}
      {!features.isPending && !available && (
        <div className="status-block status-block--empty">
          <p className="status-block__message">{t('billing.plans.paymentOff')}</p>
          <BackLink />
        </div>
      )}
      {!features.isPending && available && <Catalogue />}
    </div>
  );
}

function Loading() {
  const { t } = useTranslation();
  return (
    <div className="shop-grid shop-grid--plans" role="status" aria-label={t('billing.plans.loading')}>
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

function Catalogue() {
  const { t } = useTranslation();
  const plans = usePlans();

  if (plans.isPending) return <Loading />;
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
  const compared = plans.data.find((plan) => plan.id === COMPARED_PLAN_ID);
  return (
    <>
      <div className="shop-head">
        <h2>{t('billing.plans.heading')}</h2>
        <p>{t('billing.plans.subheading')}</p>
      </div>
      <p className="shop-note">
        {t('billing.plans.soonNote')}{' '}
        <Link to={TOPUP_ENTRY_PATH} className="action-link">
          {t('billing.topup.tab')}
        </Link>
      </p>
      <ul className="shop-grid shop-grid--plans">
        {plans.data.map((plan, index) => (
          <PlanCard
            key={plan.id}
            plan={plan}
            step={index + 1}
            steps={plans.data.length}
            compared={compared}
          />
        ))}
      </ul>
      <p className="shop-trust">{t('billing.plans.trust')}</p>
    </>
  );
}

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
}: Readonly<{ plan: PlanItem; step: number; steps: number; compared: PlanItem | undefined }>) {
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
        {paid && <p className="shop-card__unit shop-card__unit--lines">{t('billing.plans.unit')}</p>}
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
      <button type="button" className="cortex-btn cortex-btn--secondary" disabled>
        {paid ? t('billing.plans.soon') : t('billing.plans.current')}
      </button>
    </li>
  );
}
