import { Flask } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import './checkout.css';

/** Shown wherever an order is paid at the test gateway. */
export function TestPaymentNotice() {
  const { t } = useTranslation();
  return (
    <p className="test-payment-notice" role="note">
      <Flask aria-hidden="true" weight="fill" />
      <span>{t('billing.checkout.testNotice')}</span>
    </p>
  );
}
