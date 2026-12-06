import { useTranslation } from 'react-i18next';
import './batches.css';

interface BatchStatusPillProps {
  /** A batch status or a row status; the two sets are different enums and share no key. */
  readonly status: string;
  readonly kind?: 'batch' | 'row';
}

/** A status in words, never by colour alone. */
export function BatchStatusPill({ status, kind = 'batch' }: Readonly<BatchStatusPillProps>) {
  const { t } = useTranslation();
  return (
    <span className={`batch-pill batch-pill--${status}`}>
      {t(kind === 'batch' ? `batches.status.${status}` : `batches.rowStatus.${status}`)}
    </span>
  );
}
