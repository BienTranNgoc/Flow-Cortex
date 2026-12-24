import { useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { formatDateTime, formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { useModalDialog } from '../../lib/useModalDialog';
import { isNextPeriodOrder, localized } from './plans';
import type { useOpenTopup } from './useOpenTopup';
import { usePlans } from './usePlans';
import { useTopupPackages } from './useTopups';
import './billing.css';

/** "Continue or create a new one", asked when an order for another item is still open. */
export function TopupOpenDialog({ opener }: Readonly<{ opener: ReturnType<typeof useOpenTopup> }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const packages = useTopupPackages();
  const continueRef = useRef<HTMLButtonElement>(null);
  const { conflict } = opener;
  const dialogRef = useModalDialog(conflict !== null, continueRef);

  // The server names the order in Vietnamese; the catalogues give the English name.
  const pack = packages.data?.find((item) => item.name === conflict?.description);
  const plans = usePlans(undefined, conflict !== null);
  const next = isNextPeriodOrder(conflict?.description ?? '');
  const plan = plans.data?.find(
    (item) => `Gói ${item.name} (1 tháng${next ? ', kỳ tiếp theo' : ''})` === conflict?.description,
  );
  const name = plan
    ? t(next ? 'billing.plans.orderNameNext' : 'billing.plans.orderName', {
        name: localized(locale, plan.name, plan.nameEn),
      })
    : (locale === 'en' && pack?.nameEn) || conflict?.description;

  return (
    <dialog
      ref={dialogRef}
      className="refund-dialog"
      aria-labelledby="topup-open-title"
      onCancel={opener.close}
      onClose={opener.close}
    >
      {conflict && (
        <>
          <h2 className="refund-dialog__title" id="topup-open-title">
            {t('billing.topup.open.title')}
          </h2>
          <p className="refund-dialog__text">
            {t('billing.topup.open.body', {
              name,
              amount: formatNumber(conflict.amount, locale),
              time: formatDateTime(conflict.expiresAt, locale, { timeStyle: 'short' }),
            })}
          </p>
          <div className="refund-dialog__actions">
            <button type="button" className="cortex-btn cortex-btn--ghost" onClick={opener.close}>
              {t('billing.topup.open.close')}
            </button>
            <button
              type="button"
              className="cortex-btn cortex-btn--secondary"
              onClick={opener.replace}
            >
              {t('billing.topup.newOrder')}
            </button>
            <button
              ref={continueRef}
              type="button"
              className="cortex-btn cortex-btn--primary"
              onClick={opener.continueOpen}
            >
              {t('billing.topup.open.continue')}
            </button>
          </div>
        </>
      )}
    </dialog>
  );
}
