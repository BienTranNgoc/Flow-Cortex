import { useTranslation } from 'react-i18next';
import { formatAt, type Refusal } from './schedule';

interface FailureNoticeProps {
  readonly refusal: Refusal;
  /** Takes the other admin's values into the form; absent where there is no form. */
  readonly onTake?: (() => void) | undefined;
  readonly onReload: () => void;
}

/** Why a change was not saved, or not known to be saved. Field refusals are shown on their field. */
export function FailureNotice({ refusal, onTake, onReload }: Readonly<FailureNoticeProps>) {
  const { t } = useTranslation();
  if (refusal.kind === 'field' || (refusal.kind === 'overlap' && refusal.period)) return null;

  let title: string;
  let body: string | undefined;
  if (refusal.kind === 'stale') {
    const { updatedBy, updatedAt, endsAt } = refusal.period;
    title = t('authLook.failure.stale', {
      who: updatedBy ?? t('authLook.failure.someone'),
      time: formatAt(updatedAt),
    });
    body = t('authLook.failure.staleEnd', { end: formatAt(endsAt) });
  } else if (refusal.kind === 'overlap' || refusal.kind === 'other') {
    title = t('authLook.failure.notSaved');
    body = refusal.detail ?? t('authLook.failure.tryAgain');
  } else {
    title = t(`authLook.failure.${refusal.kind}.title`);
    body = t(`authLook.failure.${refusal.kind}.body`);
  }
  const take = refusal.kind === 'stale' && onTake;
  const reload =
    !take && (['stale', 'changed', 'unconfirmed'] as Refusal['kind'][]).includes(refusal.kind);

  return (
    <div className="cortex-admin-error auth-look-failure" role="alert">
      <p>
        <strong>{title}</strong> {body}
      </p>
      {take && (
        <button type="button" className="cortex-admin-btn" onClick={onTake}>
          {t('authLook.failure.take')}
        </button>
      )}
      {reload && (
        <button type="button" className="cortex-admin-btn" onClick={onReload}>
          {t('authLook.failure.reload')}
        </button>
      )}
    </div>
  );
}
