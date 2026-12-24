import { useTranslation } from 'react-i18next';

/** Stands where a buy button would while payment is not open: the price shows, nothing can be bought. */
export function NotOpenButton({ name }: Readonly<{ name: string }>) {
  const { t } = useTranslation();
  return (
    <button
      type="button"
      className="cortex-btn cortex-btn--secondary"
      disabled
      aria-label={t('billing.plans.soonNamed', { name })}
    >
      {t('billing.plans.soon')}
    </button>
  );
}
