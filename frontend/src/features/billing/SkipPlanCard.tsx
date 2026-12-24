import { SkipPlanTimeRequestTo, type RunningPlan } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { inRenewalWindow } from './plans';
import type { usePlanSkip } from './usePlanSkip';
import './topups.css';

/** For trying the simulated payment: moves the member's own plan dates earlier. */
export function SkipPlanCard({
  plan,
  skip,
}: Readonly<{ plan: RunningPlan; skip: ReturnType<typeof usePlanSkip> }>) {
  const { t } = useTranslation();
  const inWindow = inRenewalWindow(plan, Date.now());
  const busy = (to: SkipPlanTimeRequestTo) => skip.busy === to;

  return (
    <section className="page-card" aria-labelledby="plan-skip-title">
      <div className="topup-panel__head">
        <h2 className="page-section__title" id="plan-skip-title">
          {t('billing.topup.panel.title')}
        </h2>
        <span className="status-pill status-pill--draft">{t('billing.topup.test')}</span>
      </div>
      <p className="topup-note">{t('billing.plans.skip.text')}</p>
      <div className="plan-tools">
        <button
          type="button"
          className="cortex-btn cortex-btn--secondary"
          disabled={inWindow}
          aria-describedby={inWindow ? 'plan-skip-why' : undefined}
          aria-busy={busy(SkipPlanTimeRequestTo.renewal_window)}
          onClick={() => skip.skip(SkipPlanTimeRequestTo.renewal_window)}
        >
          {t('billing.plans.skip.window')}
        </button>
        {inWindow && (
          <span className="topup-note" id="plan-skip-why">
            {t('billing.plans.skip.inWindow')}
          </span>
        )}
        <button
          type="button"
          className="cortex-btn cortex-btn--secondary"
          aria-busy={busy(SkipPlanTimeRequestTo.period_end)}
          onClick={() => skip.skip(SkipPlanTimeRequestTo.period_end)}
        >
          {t('billing.plans.skip.end')}
        </button>
      </div>
    </section>
  );
}
