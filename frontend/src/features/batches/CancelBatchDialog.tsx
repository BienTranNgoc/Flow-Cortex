import { useId, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { useModalDialog } from '../../lib/useModalDialog';
import './batches.css';

interface CancelBatchDialogProps {
  readonly open: boolean;
  /** The cancel is being sent: both choices hold until it answers. */
  readonly cancelling: boolean;
  readonly onKeep: () => void;
  readonly onCancel: () => void;
}

/** The native confirmation before a batch is cancelled: focus starts on "Keep running", Escape keeps it. */
export function CancelBatchDialog({
  open,
  cancelling,
  onKeep,
  onCancel,
}: Readonly<CancelBatchDialogProps>) {
  const { t } = useTranslation();
  const titleId = useId();
  const textId = useId();
  const keepRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(open, keepRef);

  return (
    <dialog
      ref={dialogRef}
      className="batch-dialog"
      aria-labelledby={titleId}
      aria-describedby={textId}
      onCancel={(event) => {
        event.preventDefault();
        if (!cancelling) onKeep();
      }}
      onClose={() => {
        if (open && !cancelling) onKeep();
      }}
    >
      <h2 id={titleId}>{t('batches.cancelDialog.title')}</h2>
      <p id={textId}>{t('batches.cancelDialog.text')}</p>
      <div className="batch-actions">
        <button
          ref={keepRef}
          type="button"
          className="batch-btn"
          aria-disabled={cancelling}
          onClick={() => {
            if (!cancelling) onKeep();
          }}
        >
          {t('batches.cancelDialog.keep')}
        </button>
        <button
          type="button"
          className="batch-btn batch-btn--primary"
          aria-disabled={cancelling}
          aria-busy={cancelling}
          onClick={() => {
            if (!cancelling) onCancel();
          }}
        >
          {t('batches.cancelDialog.confirm')}
        </button>
      </div>
    </dialog>
  );
}
