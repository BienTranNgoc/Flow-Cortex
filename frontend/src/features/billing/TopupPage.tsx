import type { CheckoutOrderResponse, TopupPackageItem } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { useNavigate } from 'react-router-dom';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { useFeaturesQuery } from '../../app/useFeatures';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { problemDetailOf } from '../../lib/problemMessage';
import { BillingBanner } from '../credits/BillingBanner';
import { BillingHubHeader } from './BillingHubHeader';
import { TestPaymentNotice } from './TestPaymentNotice';
import { resultPath, useOpenTopup, useTopupPackages } from './useCheckout';
import './billing.css';
import './checkout.css';

/** The credit packages on sale; choosing one opens its order and sends the member to pay. */
export function TopupPage() {
  const { t } = useTranslation();
  const features = useFeaturesQuery();
  const on = features.data?.checkout === true;

  return (
    <div className="billing-page">
      <BillingHubHeader />
      {on && <Packages test={features.data?.testPayments === true} />}
      {features.isPending && <Skeleton shape="card" count={3} />}
      {features.isError && !on && (
        <StatusBlock
          kind="error"
          message={t('billing.topup.loadError')}
          action={{ label: t('billing.topup.retry'), onClick: () => void features.refetch() }}
        />
      )}
      {features.isSuccess && !on && (
        <StatusBlock kind="empty" message={t('billing.topup.turnedOff')} />
      )}
    </div>
  );
}

function Packages({ test }: Readonly<{ test: boolean }>) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const packages = useTopupPackages(true);
  const open = useOpenTopup();
  const items = packages.data?.data ?? [];

  const pay = (order: CheckoutOrderResponse) => {
    if (order.state !== 'WAITING' || !order.payUrl) {
      void navigate(resultPath(order.orderRef));
    } else if (order.payUrl.startsWith('/')) {
      void navigate(order.payUrl);
    } else {
      window.location.assign(order.payUrl);
    }
  };

  return (
    <>
      <BillingBanner />
      {test && <TestPaymentNotice />}
      {open.isError && (
        <p className="billing-field__error" role="alert">
          {problemDetailOf(open.error) ?? t('billing.topup.openError')}
        </p>
      )}
      <section aria-busy={packages.isFetching} aria-label={t('billing.topup.listLabel')}>
        {packages.isPending && <Skeleton shape="card" count={3} />}
        {packages.isError && (
          <StatusBlock
            kind="error"
            message={t('billing.topup.loadError')}
            action={{ label: t('billing.topup.retry'), onClick: () => void packages.refetch() }}
          />
        )}
        {packages.isSuccess && items.length === 0 && (
          <StatusBlock kind="empty" message={t('billing.topup.empty')} />
        )}
        {items.length > 0 && (
          <ul className="topup-packages">
            {items.map((item) => (
              <PackageCard
                key={item.id}
                item={item}
                opening={open.isPending && open.variables === item.id}
                disabled={open.isPending}
                onBuy={() => open.mutate(item.id, { onSuccess: pay })}
              />
            ))}
          </ul>
        )}
      </section>
    </>
  );
}

function PackageCard({
  item,
  opening,
  disabled,
  onBuy,
}: Readonly<{ item: TopupPackageItem; opening: boolean; disabled: boolean; onBuy: () => void }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const english = locale === 'en';
  const name = (english && item.nameEn) || item.name;
  const description = (english && item.descriptionEn) || item.description;
  const eyebrow = (english && item.eyebrowEn) || item.eyebrow;
  return (
    <li className="page-card topup-package">
      {eyebrow && <p className="topup-package__eyebrow">{eyebrow}</p>}
      <h2 className="topup-package__name">{name}</h2>
      <p className="topup-package__credits">
        {t('billing.checkout.credits', { amount: formatNumber(item.credits, locale) })}
      </p>
      <p className="topup-package__price">
        {t('billing.amount', { amount: formatNumber(item.priceVnd, locale) })}
      </p>
      {description && <p className="topup-package__description">{description}</p>}
      <button
        type="button"
        className="primary-button topup-package__buy"
        disabled={disabled}
        aria-label={t('billing.topup.buyNamed', { name })}
        onClick={onBuy}
      >
        {t(opening ? 'billing.topup.opening' : 'billing.topup.buy')}
      </button>
    </li>
  );
}
