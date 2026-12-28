import type { PlanItem, RunningPlan } from '@flow-cortex/api-client';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { useFeaturesQuery } from '../../app/useFeatures';
import { activeLocale } from '../../lib/i18n';
import { useBalance } from '../credits/useBalance';
import { BillingHubHeader } from './BillingHubHeader';
import { LowerPlanDialog, type PlanHold } from './LowerPlanDialog';
import { PlanCard, type PlanAction } from './PlanCard';
import { usePlanNotices } from './planNotices';
import {
  inRenewalWindow,
  isHigherPlan,
  localized,
  monthlyCycle,
  planUpgradePath,
  RENEW_PATH,
} from './plans';
import { RunningPlanCard } from './RunningPlanCard';
import { SkipPlanCard } from './SkipPlanCard';
import { TopupOpenDialog } from './TopupOpenDialog';
import { safeReturnPath, withReturn } from './topups';
import { useOpenTopup } from './useOpenTopup';
import { usePlans } from './usePlans';
import { usePlanSkip } from './usePlanSkip';
import { useRunningPlan } from './useRunningPlan';
import { useTopupsAvailable } from './useTopups';
import './billing.css';
import './shop.css';
import './topups.css';

/** The plan the popular one is compared with for the price of a credit. */
const COMPARED_PLAN_ID = 'basic';

/** The monthly plans: the running one, and buying or upgrading a paid one. Prices show while payment is off too. */
export function PlansPage() {
  const features = useFeaturesQuery();
  const available = useTopupsAvailable();

  return (
    <div className="billing-page">
      <BillingHubHeader />
      {features.isPending ? <Loading /> : <Catalogue available={available} />}
    </div>
  );
}

function Loading() {
  const { t } = useTranslation();
  return (
    <div
      className="shop-grid shop-grid--plans"
      role="status"
      aria-label={t('billing.plans.loading')}
    >
      <Skeleton shape="card" count={4} />
    </div>
  );
}

function BackLink() {
  const { t } = useTranslation();
  return (
    <Link to="/workflows" className="action-link">
      {t('billing.topup.toWorkflow')}
    </Link>
  );
}

function Catalogue({ available }: Readonly<{ available: boolean }>) {
  const { t } = useTranslation();
  const plans = usePlans();
  const running = useRunningPlan();
  const [params] = useSearchParams();
  const returnTo = safeReturnPath(params.get('returnTo'));
  const navigate = useNavigate();
  const opener = useOpenTopup(returnTo);
  const skip = usePlanSkip();
  const wallet = useBalance();
  // Nothing about the member's plan is said while plan pages are off.
  const answer = available ? running.data : undefined;
  const notices = usePlanNotices(answer, wallet);
  const [hold, setHold] = useState<PlanHold | null>(null);
  const planHeading = useRef<HTMLHeadingElement>(null);
  // The button that was pressed is disabled or gone after a skip.
  useEffect(() => {
    if (skip.moved) planHeading.current?.focus();
  }, [skip.moved]);

  if (plans.isPending || (available && running.isPending)) return <Loading />;
  // A failed re-read keeps the plans already on screen.
  if (!plans.data) {
    return (
      <StatusBlock
        kind="error"
        message={t('billing.plans.loadError')}
        action={{ label: t('billing.history.retry'), onClick: () => void plans.refetch() }}
      />
    );
  }
  if (plans.data.length === 0) {
    return (
      <div className="status-block status-block--empty">
        <p className="status-block__message">{t('billing.plans.empty')}</p>
        <BackLink />
      </div>
    );
  }
  const all = plans.data;
  const compared = all.find((plan) => plan.id === COMPARED_PLAN_ID);
  const off = !available || opener.failure?.kind === 'off';
  const current: RunningPlan | null = running.data?.plan ?? null;
  const next = running.data?.next ?? null;
  const shown = current ? all.filter((plan) => (monthlyCycle(plan)?.priceVnd ?? 0) > 0) : all;
  const free = all.find((plan) => (monthlyCycle(plan)?.priceVnd ?? 0) === 0);
  const renewPath = withReturn(RENEW_PATH, returnTo);
  const planShown = Boolean(answer?.plan || answer?.ended);
  const skippablePlan = skip.off ? null : (answer?.plan ?? null);

  const pressOnPlan = (running: RunningPlan, plan: PlanItem, lower: boolean) => {
    if (!lower) {
      if (next) setHold({ kind: 'upgradeWaiting', next });
      else navigate(withReturn(planUpgradePath(plan.id), returnTo));
    } else if (next) {
      setHold({ kind: 'lowerWaiting', next });
    } else if (inRenewalWindow(running, Date.now())) {
      setHold({ kind: 'lowerNow' });
    } else {
      setHold({ kind: 'lower', renewalOpensAt: running.renewalOpensAt });
    }
  };

  // Nothing can be bought until the running plan is known.
  const actionFor = (plan: PlanItem): PlanAction => {
    if (current?.planId === plan.id) return { kind: 'inUse' };
    if ((monthlyCycle(plan)?.priceVnd ?? 0) === 0) {
      return running.data ? { kind: 'inUse' } : { kind: 'none' };
    }
    if (off) return { kind: 'notOpen' };
    if (!running.data) return { kind: 'none' };
    const lower = current !== null && !isHigherPlan(all, current.planId, plan.id);
    const press = current
      ? () => pressOnPlan(current, plan, lower)
      : () => opener.openPlan(plan.id);
    return { kind: 'buy', press, lower, busy: opener.busyId === plan.id };
  };

  const announcement = skip.moved
    ? notices.flatMap((notice) => [notice.title, ...notice.lines]).join(' ')
    : '';

  return (
    <>
      <p className="visually-hidden" aria-live="polite">
        {announcement}
      </p>
      {planShown && (
        <div className="plan-now">
          <div className={skippablePlan ? 'billing-detail__grid' : undefined}>
            <RunningPlanCard
              ref={planHeading}
              plan={answer?.plan ?? null}
              wallet={wallet}
              notices={notices}
              freeName={free ? localized(activeLocale(), free.name, free.nameEn) : ''}
              renewPath={renewPath}
            />
            {skippablePlan && <SkipPlanCard plan={skippablePlan} skip={skip} />}
          </div>
          {skip.off && (
            <p role="alert" className="form-error">
              {t('billing.plans.paymentOff')}
            </p>
          )}
          {skip.failed && (
            <p role="alert" className="form-error">
              {skip.detail ?? t('billing.plans.skip.failed')}
            </p>
          )}
        </div>
      )}
      {available && !running.data && (
        <div className="topup-block">
          <StatusBlock
            kind="error"
            message={t('billing.plans.running.loadError')}
            action={{ label: t('billing.history.retry'), onClick: () => void running.refetch() }}
          />
        </div>
      )}
      <div className="shop-head">
        <h2>{t('billing.plans.heading')}</h2>
        <p>{t('billing.plans.subheading')}</p>
      </div>
      {off ? (
        <div className="status-block status-block--empty topup-block">
          <p className="status-block__message">{t('billing.plans.paymentOff')}</p>
          <BackLink />
        </div>
      ) : (
        <p className="topup-test">{t('billing.topup.testBanner')}</p>
      )}
      {opener.failure?.kind === 'error' && (
        <p role="alert" className="form-error topup-block">
          {opener.failure.detail ?? t('billing.topup.openError')}
        </p>
      )}
      <ul className="shop-grid shop-grid--plans" data-cards={shown.length}>
        {shown.map((plan) => (
          <PlanCard
            key={plan.id}
            plan={plan}
            step={all.indexOf(plan) + 1}
            steps={all.length}
            compared={compared}
            action={actionFor(plan)}
          />
        ))}
      </ul>
      <p className="shop-trust">{t('billing.plans.trust')}</p>
      <LowerPlanDialog hold={hold} renewPath={renewPath} onClose={() => setHold(null)} />
      <TopupOpenDialog opener={opener} />
    </>
  );
}
