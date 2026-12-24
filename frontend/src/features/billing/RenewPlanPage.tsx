import type { PlanItem, RunningPlan, RunningPlanResponse } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { Link, Navigate, useSearchParams } from 'react-router-dom';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { useFeaturesQuery } from '../../app/useFeatures';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { PlanCard, type Renewal } from './PlanCard';
import {
  daysLeft,
  formatPlanDay,
  inRenewalWindow,
  isHigherPlan,
  localized,
  monthlyCycle,
  PLANS_PATH,
} from './plans';
import { TopupOpenDialog } from './TopupOpenDialog';
import { safeReturnPath, withReturn } from './topups';
import { nextPeriodBusyId, useOpenTopup } from './useOpenTopup';
import { usePlans } from './usePlans';
import { useRunningPlan } from './useRunningPlan';
import { useTopupsAvailable } from './useTopups';
import './billing.css';
import './shop.css';
import './topups.css';

/** The paid plans for the next period, or why none can be bought now. */
export function RenewPlanPage() {
  const { t } = useTranslation();
  const locale = activeLocale();
  const [params] = useSearchParams();
  const returnTo = safeReturnPath(params.get('returnTo'));
  const features = useFeaturesQuery();
  const available = useTopupsAvailable();
  const plans = usePlans();
  const running = useRunningPlan();
  const opener = useOpenTopup(returnTo);
  const back = withReturn(PLANS_PATH, returnTo);

  if (!features.isPending && !available) return <Navigate to={back} replace />;

  const answer = running.data;
  const current: RunningPlan | null = answer?.plan ?? null;
  const open = current !== null && !(answer?.next ?? null) && inRenewalWindow(current, Date.now());
  let lede: string | undefined;
  if (current && open) {
    const date = formatPlanDay(current.endsAt, locale);
    const name = localized(locale, current.name, current.nameEn);
    const count = daysLeft(current.endsAt, Date.now());
    lede = `${t('billing.plans.notice.near', { name, count, date })} ${t('billing.plans.notice.nearNext', { date })}`;
  }
  const failure =
    opener.failure &&
    (opener.failure.kind === 'off'
      ? t('billing.topup.off')
      : (opener.failure.detail ?? t('billing.topup.openError')));

  const body = () => {
    if (features.isPending || plans.isPending || running.isPending) {
      return (
        <div
          className="shop-grid shop-grid--plans"
          role="status"
          aria-label={t('billing.plans.loading')}
        >
          <Skeleton shape="card" count={3} />
        </div>
      );
    }
    if (!plans.data) {
      return (
        <StatusBlock
          kind="error"
          message={t('billing.plans.loadError')}
          action={{ label: t('billing.history.retry'), onClick: () => void plans.refetch() }}
        />
      );
    }
    if (!answer) {
      return (
        <StatusBlock
          kind="error"
          message={t('billing.plans.running.loadError')}
          action={{ label: t('billing.history.retry'), onClick: () => void running.refetch() }}
        />
      );
    }
    return <Choice answer={answer} plans={plans.data} opener={opener} back={back} />;
  };

  return (
    <div className="billing-page">
      <Link to={back} className="action-link billing-detail__back">
        {t('billing.plans.confirm.toPlans')}
      </Link>
      <PageHeading title={t('billing.plans.renew.title')} lede={lede} />
      {failure && (
        <p role="alert" className="form-error topup-block">
          {failure}
        </p>
      )}
      {body()}
      <TopupOpenDialog opener={opener} />
    </div>
  );
}

/** A title, what it means and the way on, where no plan can be offered. */
function Closed({
  title,
  text,
  to,
  action,
}: Readonly<{ title: string; text?: string; to: string; action: string }>) {
  return (
    <div className="status-block status-block--empty shop-need">
      <p className="status-block__message">
        <strong>{title}</strong>
        {text}
      </p>
      <Link to={to} className="action-link">
        {action}
      </Link>
    </div>
  );
}

function Choice({
  answer,
  plans,
  opener,
  back,
}: Readonly<{
  answer: RunningPlanResponse;
  plans: readonly PlanItem[];
  opener: ReturnType<typeof useOpenTopup>;
  back: string;
}>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const current: RunningPlan | null = answer.plan;
  const next = answer.next ?? null;
  const toPlans = t('billing.plans.confirm.toPlans');

  if (!current) {
    return (
      <Closed
        title={t('billing.topup.need.title')}
        to={back}
        action={t('billing.plans.upgradePlan')}
      />
    );
  }
  if (next) {
    return (
      <Closed
        title={t('billing.plans.notice.scheduledTitle')}
        text={t('billing.plans.notice.scheduledBody', {
          name: localized(locale, next.name, next.nameEn),
          date: formatPlanDay(next.startsAt, locale),
        })}
        to={back}
        action={toPlans}
      />
    );
  }
  if (!inRenewalWindow(current, Date.now())) {
    return (
      <Closed
        title={t('billing.plans.renew.closedTitle')}
        text={t('billing.plans.renew.closedBody', {
          date: formatPlanDay(current.renewalOpensAt, locale),
        })}
        to={back}
        action={toPlans}
      />
    );
  }

  const paid = plans.filter((plan) => (monthlyCycle(plan)?.priceVnd ?? 0) > 0);
  if (paid.length === 0) {
    return <StatusBlock kind="empty" message={t('billing.plans.empty')} />;
  }
  // A running plan that is no longer offered gives nothing to compare with.
  const running = paid.find((plan) => plan.id === current.planId);

  const renewalOf = (plan: PlanItem): Renewal => {
    if (!running) return { held: false };
    if (plan.id === running.id) {
      return {
        held: true,
        relation: t('billing.plans.renew.held'),
        differences: [t('billing.plans.renew.same')],
      };
    }
    const mine = monthlyCycle(plan)!;
    const theirs = monthlyCycle(running)!;
    const credits = mine.includedCreditsPerMonth - theirs.includedCreditsPerMonth;
    const price =
      (mine.sale?.priceVnd ?? mine.priceVnd) - (theirs.sale?.priceVnd ?? theirs.priceVnd);
    const differences: string[] = [];
    if (credits !== 0) {
      differences.push(
        t(credits > 0 ? 'billing.plans.renew.creditsUp' : 'billing.plans.renew.creditsDown', {
          credits: formatNumber(Math.abs(credits), locale),
        }),
      );
    }
    if (price !== 0) {
      differences.push(
        t(price > 0 ? 'billing.plans.renew.priceUp' : 'billing.plans.renew.priceDown', {
          amount: formatNumber(Math.abs(price), locale),
        }),
      );
    }
    const higher = isHigherPlan(plans, running.id, plan.id);
    return {
      held: false,
      relation: t(higher ? 'billing.plans.renew.higher' : 'billing.plans.renew.lower'),
      differences,
    };
  };

  return (
    <>
      <p className="topup-test">{t('billing.topup.testBanner')}</p>
      <ul className="shop-grid shop-grid--plans" data-cards={paid.length}>
        {paid.map((plan) => {
          const renewal = renewalOf(plan);
          return (
            <PlanCard
              key={plan.id}
              plan={plan}
              step={plans.indexOf(plan) + 1}
              steps={plans.length}
              renewal={renewal}
              action={{
                kind: 'renew',
                held: renewal.held,
                busy: opener.busyId === nextPeriodBusyId(plan.id),
                press: () => opener.openPlan(plan.id, true),
              }}
            />
          );
        })}
      </ul>
      <p className="shop-trust">{t('billing.plans.trust')}</p>
    </>
  );
}
