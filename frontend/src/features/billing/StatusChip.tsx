import { useTranslation } from 'react-i18next';
import './billing.css';

interface StatusChipProps {
  readonly status: string;
  readonly late?: boolean;
}

/** The payment status as words on a tone, so colour never carries the meaning alone. */
export function StatusChip({ status, late = false }: Readonly<StatusChipProps>) {
  const { t } = useTranslation();
  const label = late && status === 'succeeded' ? 'paidLate' : status;
  return (
    <span className={`billing-chip billing-chip--${status}`}>{t(`billing.status.${label}`)}</span>
  );
}
