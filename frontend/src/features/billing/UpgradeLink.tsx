import { Sparkle } from '@phosphor-icons/react/dist/csr/Sparkle';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { activeLocale } from '../../lib/i18n';
import { largestSale, localized, PLANS_PATH } from './plans';
import { PLANS_PROMO_STALE_MS, usePlans } from './usePlans';
import { useRunningPlan } from './useRunningPlan';
import { useTopupsAvailable } from './useTopups';
import './UpgradeLink.css';

/** The way to the plans from any page; none while plan pages are off or on the highest plan. */
export function UpgradeLink({ onNavigate }: Readonly<{ onNavigate?: () => void }>) {
  const available = useTopupsAvailable();
  return available ? <Offer onNavigate={onNavigate} /> : null;
}

function Offer({ onNavigate }: Readonly<{ onNavigate: (() => void) | undefined }>) {
  const { t } = useTranslation();
  const plans = usePlans(PLANS_PROMO_STALE_MS);
  const sale = largestSale(plans.data ?? []);
  const running = useRunningPlan().data?.plan;
  if (running && plans.data?.at(-1)?.id === running.planId) return null;
  const label = sale
    ? t('billing.plans.upgradeSale', {
        campaign: localized(activeLocale(), sale.campaign.name, sale.campaign.nameEn),
        percent: sale.percent,
      })
    : undefined;

  return (
    <Link to={PLANS_PATH} className="upgrade-link" aria-label={label} onClick={onNavigate}>
      <Sparkle size={16} weight="fill" aria-hidden="true" />
      <span>{t('billing.plans.upgrade')}</span>
      {sale && (
        <span className="upgrade-link__percent" aria-hidden="true">
          −{sale.percent}%
        </span>
      )}
    </Link>
  );
}
