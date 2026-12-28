import { useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { activeLocale } from '../../lib/i18n';
import { useModalDialog } from '../../lib/useModalDialog';
import { formatPlanDay, localized } from './plans';
import './billing.css';

interface WaitingPlan {
  readonly name: string;
  readonly nameEn: string;
  readonly startsAt: string;
}

/** Why the pressed plan cannot be bought from here. */
export type PlanHold =
  /** A smaller plan before the last days: from which day it can be chosen. */
  | { readonly kind: 'lower'; readonly renewalOpensAt: string }
  /** A smaller plan in the last days: the renewal page sells it. */
  | { readonly kind: 'lowerNow' }
  /** A smaller or a higher plan while the next period is booked. */
  | { readonly kind: 'lowerWaiting' | 'upgradeWaiting'; readonly next: WaitingPlan };

/** The explanation for a plan that cannot be bought; `hold` is null while the dialog is closed. */
export function LowerPlanDialog({
  hold,
  renewPath,
  onClose,
}: Readonly<{ hold: PlanHold | null; renewPath: string; onClose: () => void }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const closeRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(hold !== null, closeRef);

  const body = () => {
    if (!hold) return null;
    if (hold.kind === 'lower') {
      return t('billing.plans.lower.body', { date: formatPlanDay(hold.renewalOpensAt, locale) });
    }
    if (hold.kind === 'lowerNow') return t('billing.plans.lower.now');
    const name = localized(locale, hold.next.name, hold.next.nameEn);
    const date = formatPlanDay(hold.next.startsAt, locale);
    return t(
      hold.kind === 'upgradeWaiting'
        ? 'billing.plans.lower.blockedUpgrade'
        : 'billing.plans.lower.blockedLower',
      { name, date },
    );
  };
  const booked = hold?.kind === 'lowerWaiting' || hold?.kind === 'upgradeWaiting';

  return (
    <dialog
      ref={dialogRef}
      className="refund-dialog"
      aria-labelledby="lower-plan-title"
      onCancel={onClose}
      onClose={onClose}
    >
      {hold && (
        <>
          <h2 className="refund-dialog__title" id="lower-plan-title">
            {t(booked ? 'billing.plans.notice.scheduledTitle' : 'billing.plans.lower.title')}
          </h2>
          <p className="refund-dialog__text">{body()}</p>
          <div className="refund-dialog__actions">
            <button
              ref={closeRef}
              type="button"
              className={`cortex-btn cortex-btn--${hold.kind === 'lowerNow' ? 'secondary' : 'primary'}`}
              onClick={onClose}
            >
              {t('billing.plans.lower.close')}
            </button>
            {hold.kind === 'lowerNow' && (
              <Link to={renewPath} className="cortex-btn cortex-btn--primary">
                {t('billing.plans.lower.openRenew')}
              </Link>
            )}
          </div>
        </>
      )}
    </dialog>
  );
}
