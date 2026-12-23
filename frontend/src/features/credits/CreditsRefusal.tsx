import { useTranslation } from 'react-i18next';
import { Link, useLocation } from 'react-router-dom';
import { PLANS_PATH } from '../billing/plans';
import { TOPUP_ENTRY_PATH, withReturn } from '../billing/topups';
import { useRunningPlan } from '../billing/useRunningPlan';
import { useTopupEntryOpen, useTopupsAvailable } from '../billing/useTopups';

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
  const plansOpen = useTopupsAvailable();
  const running = useRunningPlan();
  // Only a member on a paid plan can top up while plans are sold; no link until that is known.
  const toPlans = plansOpen && !running.data?.plan;
  const here = pathname + search;
  return (
    <div role="alert" className="form-error">
      <p>{message}</p>
      {topupOpen && !(plansOpen && running.isPending) && (
        <p>
          <Link
            to={withReturn(toPlans ? PLANS_PATH : TOPUP_ENTRY_PATH, here)}
            className="action-link"
          >
            {t(toPlans ? 'billing.plans.upgradePlan' : 'billing.topup.tab')}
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
