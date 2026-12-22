import { zodResolver } from '@hookform/resolvers/zod';
import { ApiError } from '@flow-cortex/api-client';
import { useId, useState, type FormEvent } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { useModalDialog } from '../../app/useModalDialog';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import {
  adjustmentSchema,
  REASON_MAX,
  signedAmount,
  type AdjustmentFormValues,
} from './adjustmentSchema';
import { useAdjustCredits, type Adjustment } from './useMemberCredits';

const EMPTY: AdjustmentFormValues = { direction: 'add', amount: '', reason: '' };
const PASSWORD_MAX = 72;

interface AdjustCreditFormProps {
  readonly userId: string;
  readonly memberName: string;
  readonly balance: number;
  readonly limit: number;
}

/** Amount, direction and reason; sending asks for the admin's password in a dialog that repeats what will happen. */
export function AdjustCreditForm({ userId, memberName, balance, limit }: AdjustCreditFormProps) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const ids = useId();
  const adjust = useAdjustCredits(userId);
  const [pendingAdjustment, setPendingAdjustment] = useState<Adjustment>();
  const [confirming, setConfirming] = useState(false);
  const {
    register,
    handleSubmit,
    reset,
    formState: { errors },
  } = useForm<AdjustmentFormValues>({
    resolver: zodResolver(adjustmentSchema(limit)),
    defaultValues: EMPTY,
  });

  const review = handleSubmit((values) => {
    const amount = signedAmount(values);
    const same =
      pendingAdjustment?.amount === amount && pendingAdjustment.reason === values.reason;
    if (!same) {
      setPendingAdjustment({
        amount,
        reason: values.reason,
        idempotencyKey: crypto.randomUUID(),
      });
    }
    adjust.reset();
    setConfirming(true);
  });

  const send = (password: string) => {
    if (!pendingAdjustment) return;
    adjust.mutate(
      { ...pendingAdjustment, password },
      {
        onSuccess: () => {
          setConfirming(false);
          setPendingAdjustment(undefined);
          reset(EMPTY);
        },
      },
    );
  };

  const amountError = errors.amount?.message;
  const reasonError = errors.reason?.message;
  let failure: string | undefined;
  if (adjust.isError) {
    failure =
      (adjust.error instanceof ApiError ? adjust.error.problem?.detail : undefined) ??
      t('credits.form.failed');
  }

  return (
    <>
      <form onSubmit={review} noValidate aria-label={t('credits.form.title')}>
        <div className="cortex-admin-field">
          <label htmlFor={`${ids}-direction`}>{t('credits.form.direction')}</label>
          <select id={`${ids}-direction`} {...register('direction')}>
            <option value="add">{t('credits.form.add')}</option>
            <option value="remove">{t('credits.form.remove')}</option>
          </select>
        </div>
        <div className="cortex-admin-field">
          <label htmlFor={`${ids}-amount`}>{t('credits.form.amount')}</label>
          <input
            id={`${ids}-amount`}
            inputMode="numeric"
            autoComplete="off"
            aria-invalid={amountError !== undefined}
            aria-describedby={`${ids}-amount-hint`}
            {...register('amount')}
          />
          <small id={`${ids}-amount-hint`}>
            {t('credits.form.amountHint', { limit: formatNumber(limit, locale) })}
          </small>
          {amountError && (
            <p className="cortex-admin-form-error" role="alert">
              {t(amountError, { limit: formatNumber(limit, locale) })}
            </p>
          )}
        </div>
        <div className="cortex-admin-field">
          <label htmlFor={`${ids}-reason`}>{t('credits.form.reason')}</label>
          <textarea
            id={`${ids}-reason`}
            rows={3}
            maxLength={REASON_MAX}
            aria-invalid={reasonError !== undefined}
            aria-describedby={`${ids}-reason-hint`}
            {...register('reason')}
          />
          <small id={`${ids}-reason-hint`}>{t('credits.form.reasonHint')}</small>
          {reasonError && (
            <p className="cortex-admin-form-error" role="alert">
              {t(reasonError)}
            </p>
          )}
        </div>
        <button type="submit" className="cortex-admin-btn cortex-admin-btn--primary">
          {t('credits.form.review')}
        </button>
        {adjust.isSuccess && (
          <output className="cortex-admin-form-success">
            {t('credits.form.done', { balance: formatNumber(adjust.data.balance, locale) })}
          </output>
        )}
      </form>
      {confirming && pendingAdjustment && (
        <ConfirmAdjustmentDialog
          summary={t(
            pendingAdjustment.amount > 0 ? 'credits.confirm.add' : 'credits.confirm.remove',
            {
              amount: formatNumber(Math.abs(pendingAdjustment.amount), locale),
              name: memberName,
              balance: formatNumber(balance + pendingAdjustment.amount, locale),
            },
          )}
          pending={adjust.isPending}
          error={failure}
          onConfirm={send}
          onClose={() => setConfirming(false)}
        />
      )}
    </>
  );
}

interface ConfirmAdjustmentDialogProps {
  readonly summary: string;
  readonly pending: boolean;
  /** Shown in the dialog so a wrong password or a refusal is read where it can be corrected. */
  readonly error: string | undefined;
  readonly onConfirm: (password: string) => void;
  readonly onClose: () => void;
}

function ConfirmAdjustmentDialog({
  summary,
  pending,
  error,
  onConfirm,
  onClose,
}: ConfirmAdjustmentDialogProps) {
  const { t } = useTranslation();
  const ids = useId();
  const dialogRef = useModalDialog();
  const [password, setPassword] = useState('');

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (!pending && password !== '') onConfirm(password);
  };

  return (
    <dialog
      ref={dialogRef}
      className="cortex-admin-account-dialog"
      aria-labelledby={`${ids}-title`}
      aria-describedby={`${ids}-summary`}
      onClose={onClose}
      onCancel={(event) => {
        // A sent adjustment cannot be taken back, so Esc must not look like it abandons one.
        if (pending) event.preventDefault();
      }}
    >
      <form className="member-credits__dialog" onSubmit={submit} noValidate>
        <h2 id={`${ids}-title`}>{t('credits.confirm.title')}</h2>
        <p id={`${ids}-summary`}>{summary}</p>
        <div className="cortex-admin-field">
          <label htmlFor={`${ids}-password`}>{t('credits.confirm.password')}</label>
          <input
            id={`${ids}-password`}
            type="password"
            autoComplete="current-password"
            maxLength={PASSWORD_MAX}
            value={password}
            aria-describedby={error ? `${ids}-error` : undefined}
            onChange={(event) => setPassword(event.target.value)}
          />
        </div>
        {error && (
          <p id={`${ids}-error`} className="cortex-admin-form-error" role="alert">
            {error}
          </p>
        )}
        <div className="member-credits__dialog-actions">
          <button
            type="button"
            className="cortex-admin-btn"
            disabled={pending}
            onClick={() => dialogRef.current?.close()}
          >
            {t('credits.confirm.cancel')}
          </button>
          <button
            type="submit"
            className="cortex-admin-btn cortex-admin-btn--primary"
            disabled={pending || password === ''}
          >
            {t(pending ? 'credits.confirm.working' : 'credits.confirm.submit')}
          </button>
        </div>
      </form>
    </dialog>
  );
}
