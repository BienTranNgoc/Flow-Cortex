import { useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { useModalDialog } from '../../app/useModalDialog';

/** The bounds the API checks. */
const REASON_MIN = 10;
const REASON_MAX = 500;

interface ReadReasonDialogProps {
  readonly pending: boolean;
  readonly error: string | undefined;
  readonly onConfirm: (reason: string) => void;
  readonly onClose: () => void;
}

/** Asks why a member's conversation is about to be read; it stays open on a failure so the cause is read in place. */
export function ReadReasonDialog({
  pending,
  error,
  onConfirm,
  onClose,
}: Readonly<ReadReasonDialogProps>) {
  const { t } = useTranslation();
  const titleId = useId();
  const descriptionId = useId();
  const reasonId = useId();
  const errorId = useId();
  const dialogRef = useModalDialog();
  const reasonRef = useRef<HTMLTextAreaElement>(null);
  const [reason, setReason] = useState('');
  const [invalid, setInvalid] = useState(false);

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (pending) return;
    if (reason.trim().length < REASON_MIN) {
      setInvalid(true);
      reasonRef.current?.focus();
      return;
    }
    onConfirm(reason.trim());
  };

  return (
    <dialog
      ref={dialogRef}
      className="cortex-admin-account-dialog"
      aria-labelledby={titleId}
      aria-describedby={descriptionId}
      onClose={onClose}
    >
      <form className="chat-log-dialog" onSubmit={submit} noValidate>
        <h2 id={titleId}>{t('chat.log.dialog.title')}</h2>
        <p id={descriptionId}>{t('chat.log.dialog.description')}</p>
        <div className="cortex-admin-field">
          <label htmlFor={reasonId}>
            {t('chat.log.dialog.reason', { min: REASON_MIN, max: REASON_MAX })}
          </label>
          <textarea
            id={reasonId}
            ref={reasonRef}
            rows={3}
            maxLength={REASON_MAX}
            value={reason}
            required
            readOnly={pending}
            aria-invalid={invalid ? true : undefined}
            aria-describedby={invalid ? errorId : undefined}
            onChange={(event) => {
              setReason(event.target.value);
              setInvalid(false);
            }}
          />
          {invalid && (
            <p id={errorId} className="cortex-admin-form-error" role="alert">
              {t('chat.log.dialog.reasonInvalid', { min: REASON_MIN })}
            </p>
          )}
        </div>
        {error && (
          <p className="cortex-admin-form-error" role="alert">
            {error}
          </p>
        )}
        <div className="chat-log-dialog__actions">
          <button
            type="button"
            className="cortex-admin-btn"
            onClick={() => dialogRef.current?.close()}
          >
            {t('chat.log.dialog.cancel')}
          </button>
          <button
            type="submit"
            className="cortex-admin-btn cortex-admin-btn--primary"
            aria-disabled={pending}
          >
            {t(pending ? 'chat.log.dialog.working' : 'chat.log.dialog.confirm')}
          </button>
        </div>
      </form>
    </dialog>
  );
}
