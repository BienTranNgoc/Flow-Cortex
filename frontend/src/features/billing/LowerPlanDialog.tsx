import { useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { activeLocale } from '../../lib/i18n';
import { useModalDialog } from '../../lib/useModalDialog';
import { formatPlanDay } from './plans';
import './billing.css';

/** Why a smaller plan cannot be bought now; `endsAt` is null while the dialog is closed. */
export function LowerPlanDialog({
  endsAt,
  onClose,
}: Readonly<{ endsAt: string | null; onClose: () => void }>) {
  const { t } = useTranslation();
  const closeRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(endsAt !== null, closeRef);

  return (
    <dialog
      ref={dialogRef}
      className="refund-dialog"
      aria-labelledby="lower-plan-title"
      onCancel={onClose}
      onClose={onClose}
    >
      {endsAt !== null && (
        <>
          <h2 className="refund-dialog__title" id="lower-plan-title">
            {t('billing.plans.lower.title')}
          </h2>
          <p className="refund-dialog__text">
            {t('billing.plans.lower.body', { date: formatPlanDay(endsAt, activeLocale()) })}
          </p>
          <div className="refund-dialog__actions">
            <button
              ref={closeRef}
              type="button"
              className="cortex-btn cortex-btn--primary"
              onClick={onClose}
            >
              {t('billing.plans.lower.close')}
            </button>
          </div>
        </>
      )}
    </dialog>
  );
}
