import type { PlanCycle, PlanItem } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { Navigate } from 'react-router-dom';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { useFeaturesQuery } from '../../app/useFeatures';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { BillingHubHeader } from './BillingHubHeader';
import { Packages } from './CheckoutPage';
import { NotOpenButton } from './NotOpenButton';
import { PLANS_PATH } from './plans';
import { usePlans } from './usePlans';
import { useTopupsAvailable } from './useTopups';
import './billing.css';
import './checkout.css';

/**
 * Every plan and credit package of the catalogue with its price. Packages lead to checkout; a plan says it is
 * not open yet, because nothing can sell a subscription. While VietQR is on, the plans page takes its place.
 */
export function PricingPage() {
  const { t } = useTranslation();
  const features = useFeaturesQuery();
  const vietQr = useTopupsAvailable();

  if (vietQr) return <Navigate to={PLANS_PATH} replace />;
  return (
    <div className="billing-page">
      <BillingHubHeader />
      <section aria-labelledby="pricing-packages">
        <h2 id="pricing-packages" className="page-section__title">
          {t('billing.pricing.packages')}
        </h2>
        {features.isPending ? (
          <Skeleton shape="card" count={3} />
        ) : (
          <Packages
            onSale={features.data?.checkout === true}
            test={features.data?.testPayments === true}
          />
        )}
      </section>
      <Plans />
    </div>
  );
}

function Plans() {
  const { t } = useTranslation();
  const plans = usePlans();
  const items = plans.data ?? [];

  return (
    <section
      className="pricing-plans"
      aria-labelledby="pricing-plans"
      aria-busy={plans.isFetching}
    >
      <h2 id="pricing-plans" className="page-section__title">
        {t('billing.pricing.plans')}
      </h2>
      {plans.isPending && <Skeleton shape="card" count={3} />}
      {plans.isError && !plans.data && (
        <StatusBlock
          kind="error"
          message={t('billing.pricing.plansError')}
          action={{ label: t('billing.pricing.retry'), onClick: () => void plans.refetch() }}
        />
      )}
      {plans.isSuccess && items.length === 0 && (
        <StatusBlock kind="empty" message={t('billing.pricing.plansEmpty')} />
      )}
      {items.length > 0 && (
        <>
          <p>{t('billing.pricing.plansNote')}</p>
          <ul className="topup-packages">
            {items.map((plan) => (
              <PlanCard key={plan.id} plan={plan} />
            ))}
          </ul>
        </>
      )}
    </section>
  );
}

function PlanCard({ plan }: Readonly<{ plan: PlanItem }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const english = locale === 'en';
  const name = (english && plan.nameEn) || plan.name;
  const tagline = (english && plan.taglineEn) || plan.taglineVi;
  const benefits = plan.marketingFeatures[locale];

  return (
    <li className="page-card topup-package">
      {plan.isPopular && <p className="topup-package__eyebrow">{t('billing.pricing.popular')}</p>}
      <h3 className="topup-package__name">{name}</h3>
      {plan.cycles.length === 0 && (
        <p className="topup-package__description">{t('billing.pricing.noPrice')}</p>
      )}
      {plan.cycles.map((cycle) => (
        <CyclePrice key={cycle.billingCycle} cycle={cycle} />
      ))}
      {tagline && <p className="topup-package__description">{tagline}</p>}
      {benefits.length > 0 && (
        <ul className="pricing-plans__benefits">
          {benefits.map((benefit) => (
            <li key={benefit}>{benefit}</li>
          ))}
        </ul>
      )}
      <NotOpenButton name={name} />
    </li>
  );
}

function CyclePrice({ cycle }: Readonly<{ cycle: PlanCycle }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const amount = (value: number) => t('billing.amount', { amount: formatNumber(value, locale) });
  const price = amount(cycle.sale?.priceVnd ?? cycle.priceVnd);
  const per = cycle.billingCycle === 'yearly' ? 'perYear' : 'perMonth';
  return (
    <>
      {cycle.sale && (
        <p className="topup-package__description">
          {t('billing.plans.was', { amount: amount(cycle.priceVnd) })}
        </p>
      )}
      <p className="topup-package__credits">
        {t(cycle.priceVnd === 0 ? 'billing.pricing.free' : `billing.pricing.${per}`, { price })}
      </p>
      {cycle.includedCreditsPerMonth > 0 && (
        <p className="topup-package__price">
          {t('billing.pricing.creditsPerMonth', {
            amount: formatNumber(cycle.includedCreditsPerMonth, locale),
          })}
        </p>
      )}
    </>
  );
}
