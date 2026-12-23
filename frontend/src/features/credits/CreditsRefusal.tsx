import { useTranslation } from 'react-i18next';
import { Link, useLocation } from 'react-router-dom';
import { TOPUP_ENTRY_PATH, withReturn } from '../billing/topups';
import { useTopupEntryOpen } from '../billing/useTopups';

/**
 * A start refused for credits. "Run anyway" appears only when `onRunAnyway` is given; while
 * `busy` it stays focusable and a press changes nothing.
 */
export function CreditsRefusal({
  message,
  busy,
  onRunAnyway,
}: Readonly<{ message: string; busy: boolean; onRunAnyway?: (() => void) | undefined }>) {
  const { t } = useTranslation();
  const { pathname, search } = useLocation();
  const topupOpen = useTopupEntryOpen();
  return (
    <div role="alert" className="form-error">
      <p>{message}</p>
      {topupOpen && (
        <p>
          <Link to={withReturn(TOPUP_ENTRY_PATH, pathname + search)} className="action-link">
            {t('billing.topup.tab')}
          </Link>
        </p>
      )}
      {onRunAnyway && (
        <button type="button" aria-busy={busy} onClick={() => !busy && onRunAnyway()}>
          {t('credits.runAnyway')}
        </button>
      )}
    </div>
  );
}
