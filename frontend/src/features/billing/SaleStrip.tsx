import { X } from '@phosphor-icons/react/dist/csr/X';
import type { PlanSale } from '@flow-cortex/api-client';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useLocation } from 'react-router-dom';
import { formatDateTime } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { largestSale, localized, PLANS_PATH, saleStripClosedKey } from './plans';
import { PLANS_PROMO_STALE_MS, usePlans } from './usePlans';
import { useTopupsAvailable } from './useTopups';
import './SaleStrip.css';

/** The workflow editor and chat take their height from the viewport. */
const FULL_HEIGHT_PATHS = /^\/(chat(\/|$)|workflows\/[^/]+\/edit\/?$)/;

function storedClosed(slug: string): boolean {
  try {
    return localStorage.getItem(saleStripClosedKey(slug)) !== null;
  } catch {
    // Storage can be blocked; closing then lasts for this visit.
    return false;
  }
}

/** Announces the running sale above the header until the member closes it. */
export function SaleStrip() {
  const available = useTopupsAvailable();
  const { pathname } = useLocation();
  return available && !FULL_HEIGHT_PATHS.test(pathname) ? <Announcement /> : null;
}

function Announcement() {
  const plans = usePlans(PLANS_PROMO_STALE_MS);
  const sale = largestSale(plans.data ?? []);
  const [closedSlug, setClosedSlug] = useState<string>();
  if (!sale) return null;
  const { slug } = sale.campaign;
  if (closedSlug === slug || storedClosed(slug)) return null;

  const close = () => {
    try {
      localStorage.setItem(saleStripClosedKey(slug), '1');
    } catch {
      // Not persisted; the strip still closes now.
    }
    setClosedSlug(slug);
    // The pressed button is about to disappear.
    document.getElementById('main')?.focus();
  };

  return <Strip sale={sale} onClose={close} />;
}

function Strip({ sale, onClose }: Readonly<{ sale: PlanSale; onClose: () => void }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const campaign = localized(locale, sale.campaign.name, sale.campaign.nameEn);
  return (
    <div className="sale-strip" role="region" aria-label={campaign}>
      <p className="sale-strip__text">
        {t('billing.plans.strip', {
          campaign,
          percent: sale.percent,
          date: formatDateTime(sale.campaign.endsAt, locale, {
            dateStyle: 'medium',
            timeZone: 'Asia/Ho_Chi_Minh',
          }),
        })}{' '}
        <Link to={PLANS_PATH} className="action-link sale-strip__link">
          {t('billing.plans.seePrices')}
        </Link>
      </p>
      <button
        type="button"
        className="sale-strip__close"
        aria-label={t('billing.plans.closeStrip')}
        onClick={onClose}
      >
        <X size={18} aria-hidden="true" />
      </button>
    </div>
  );
}
