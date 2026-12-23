import { useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { problemDetailOf } from '../../../lib/problemMessage';
import { ModalShell } from '../../assets/components/ModalShell';
import '../../assets/assets.css';
import './reviews.css';

const DETAILS_MAX = 1000;

interface ReportDialogProps<R extends string> {
  readonly open: boolean;
  readonly title: string;
  readonly reasons: readonly R[];
  readonly pending: boolean;
  readonly error: unknown;
  /** Set once the member has reported this; the form gives way to that sentence. */
  readonly reported: boolean;
  /** Whether an earlier report is still being looked up. */
  readonly checking?: boolean;
  readonly onSubmit: (report: { reason: R; details: string | null }) => void;
  readonly onClose: () => void;
}

/** One reason and an optional note, for a workflow or a review. */
export function ReportDialog<R extends string>({
  open,
  title,
  reasons,
  pending,
  error,
  reported,
  checking = false,
  onSubmit,
  onClose,
}: Readonly<ReportDialogProps<R>>) {
  const { t } = useTranslation();
  const bodyRef = useRef<HTMLDivElement>(null);
  return (
    <ModalShell
      open={open}
      title={title}
      initialFocus={bodyRef}
      busy={pending}
      onCancel={onClose}
    >
      <div ref={bodyRef} tabIndex={-1} className="report-body">
        {checking && <p role="status">{t('reviews.report.checking')}</p>}
        {reported && <output>{t('reviews.report.done')}</output>}
        {!checking && !reported && (
          <ReportForm
            reasons={reasons}
            pending={pending}
            error={error}
            onSubmit={onSubmit}
            onClose={onClose}
          />
        )}
        {(checking || reported) && (
          <div className="assets-dialog__actions">
            <button type="button" onClick={onClose}>
              {t('reviews.close')}
            </button>
          </div>
        )}
      </div>
    </ModalShell>
  );
}

function ReportForm<R extends string>({
  reasons,
  pending,
  error,
  onSubmit,
  onClose,
}: Readonly<Pick<ReportDialogProps<R>, 'reasons' | 'pending' | 'error' | 'onSubmit' | 'onClose'>>) {
  const { t } = useTranslation();
  const [reason, setReason] = useState<R | null>(null);
  const [details, setDetails] = useState('');
  const [missing, setMissing] = useState(false);
  const name = useId();
  const detailsId = useId();
  const missingId = useId();

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (pending) return;
    if (reason === null) {
      setMissing(true);
      return;
    }
    onSubmit({ reason, details: details.trim() || null });
  };

  return (
    <form onSubmit={submit} noValidate>
      <fieldset className="report-reasons" aria-describedby={missing ? missingId : undefined}>
        <legend>{t('reviews.report.reasonLabel')}</legend>
        {reasons.map((value) => (
          <label key={value}>
            <input
              type="radio"
              name={name}
              value={value}
              checked={reason === value}
              onChange={() => {
                setReason(value);
                setMissing(false);
              }}
            />
            <span>{t(`reviews.report.reason.${value}`)}</span>
          </label>
        ))}
      </fieldset>
      {missing && (
        <p id={missingId} role="alert">
          {t('reviews.report.reasonMissing')}
        </p>
      )}
      <label htmlFor={detailsId}>{t('reviews.report.details')}</label>
      <textarea
        id={detailsId}
        className="review-textarea"
        rows={3}
        maxLength={DETAILS_MAX}
        value={details}
        onChange={(event) => setDetails(event.target.value)}
      />
      {Boolean(error) && (
        <p role="alert">{problemDetailOf(error) ?? t('reviews.report.failed')}</p>
      )}
      <div className="assets-dialog__actions">
        <button type="button" disabled={pending} onClick={onClose}>
          {t('reviews.cancel')}
        </button>
        <button
          type="submit"
          className="cortex-btn cortex-btn--primary"
          disabled={pending}
          aria-busy={pending || undefined}
        >
          {t(pending ? 'reviews.report.sending' : 'reviews.report.send')}
        </button>
      </div>
    </form>
  );
}
