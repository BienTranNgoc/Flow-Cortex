import { useTranslation } from 'react-i18next';
import './checkout.css';

/** Stands where a buy button would, for something that has a price and cannot be bought yet. */
export function NotOpenButton({ name }: Readonly<{ name: string }>) {
  const { t } = useTranslation();
  return (
    <button
      type="button"
      className="topup-package__buy"
      disabled
      aria-label={t('billing.pricing.notOpenNamed', { name })}
    >
      {t('billing.pricing.notOpen')}
    </button>
  );
}
