import type { TopupPackageItem } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { Link, useSearchParams } from 'react-router-dom';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { useFeaturesQuery } from '../../app/useFeatures';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { BillingHubHeader } from './BillingHubHeader';
import { NotOpenButton } from './NotOpenButton';
import { TickIcon, TierIcon } from './ShopIcons';
import { TopupOpenDialog } from './TopupOpenDialog';
import { bestValueId, safeReturnPath, withReturn } from './topups';
import { PLANS_PATH } from './plans';
import { useOpenTopup } from './useOpenTopup';
import { useRunningPlan } from './useRunningPlan';
import { useTopupPackages, useTopupsAvailable } from './useTopups';
import './billing.css';
import './shop.css';
import './topups.css';

/** The credit packages; choosing one opens an order. Prices show while payment is off too. */
export function TopupPage() {
  const { t } = useTranslation();
  const [params] = useSearchParams();
  const returnTo = safeReturnPath(params.get('returnTo'));
  const features = useFeaturesQuery();
  const available = useTopupsAvailable();
  const packages = useTopupPackages();
  const opener = useOpenTopup(returnTo);
  const off = (!features.isPending && !available) || opener.failure?.kind === 'off';
  const running = useRunningPlan();
  const loading = features.isPending || (available && running.isPending);
  // Only a member on a paid plan can top up; an unread plan counts as none.
  const locked = !off && !running.data?.plan;
  const back = (
    <Link to={returnTo ?? '/workflows'} className="action-link">
      {t('billing.topup.toWorkflow')}
    </Link>
  );

  const rows = packages.data ?? [];
  const best = bestValueId(rows);

  return (
    <div className="billing-page">
      <BillingHubHeader />

      {(packages.isPending || loading) && (
        <div
          className="shop-grid shop-grid--packs"
          role="status"
          aria-label={t('billing.topup.loading')}
        >
          <Skeleton shape="card" count={3} />
        </div>
      )}
      {packages.isError && (
        <StatusBlock
          kind="error"
          message={t('billing.topup.loadError')}
          action={{ label: t('billing.history.retry'), onClick: () => void packages.refetch() }}
        />
      )}
      {packages.isSuccess && !loading && rows.length === 0 && (
        <div className="status-block status-block--empty">
          <p className="status-block__message">{t('billing.topup.empty')}</p>
          {back}
        </div>
      )}
      {packages.isSuccess && !loading && rows.length > 0 && (
        <>
          {locked && running.data && (
            <div className="status-block status-block--empty shop-need">
              <p className="status-block__message">
                <strong>{t('billing.topup.need.title')}</strong>
                {t('billing.topup.need.body')}
              </p>
              <Link
                to={withReturn(PLANS_PATH, returnTo)}
                className="cortex-btn cortex-btn--primary"
              >
                {t('billing.plans.upgradePlan')}
              </Link>
            </div>
          )}
          {locked && !running.data && (
            <div className="topup-block">
              <StatusBlock
                kind="error"
                message={t('billing.plans.running.loadError')}
                action={{
                  label: t('billing.history.retry'),
                  onClick: () => void running.refetch(),
                }}
              />
            </div>
          )}
          <div className="shop-head">
            <h2>{t('billing.topup.heading')}</h2>
            <p>{t('billing.topup.subheading')}</p>
          </div>
          {off ? (
            <div className="status-block status-block--empty topup-block">
              <p className="status-block__message">{t('billing.topup.off')}</p>
              {back}
            </div>
          ) : (
            <p className="topup-test">{t('billing.topup.testBanner')}</p>
          )}
          {opener.failure?.kind === 'error' && (
            <p role="alert" className="form-error topup-block">
              {opener.failure.detail ?? t('billing.topup.openError')}
            </p>
          )}
          <ul className="shop-grid shop-grid--packs">
            {rows.map((pack, index) => (
              <PackageCard
                key={pack.id}
                pack={pack}
                step={index + 1}
                steps={rows.length}
                best={pack.id === best}
                busy={opener.busyId === pack.id}
                locked={locked}
                onChoose={off ? undefined : () => opener.open(pack.id)}
              />
            ))}
          </ul>
          <p className="shop-trust">{t('billing.topup.trust')}</p>
        </>
      )}
      <TopupOpenDialog opener={opener} />
    </div>
  );
}

function PackageCard({
  pack,
  step,
  steps,
  best,
  busy,
  locked,
  onChoose,
}: Readonly<{
  pack: TopupPackageItem;
  step: number;
  steps: number;
  best: boolean;
  busy: boolean;
  locked: boolean;
  onChoose: (() => void) | undefined;
}>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const copy = (vi: string | null, en: string | null) => (locale === 'en' && en) || vi;
  const name = copy(pack.name, pack.nameEn) ?? pack.name;
  const eyebrow = copy(pack.eyebrow, pack.eyebrowEn);
  const description = copy(pack.description, pack.descriptionEn);

  return (
    <li className="shop-card" data-best={best || undefined}>
      {best && <span className="shop-card__badge">{t('billing.topup.best')}</span>}
      <span className="shop-card__icon" aria-hidden="true">
        <TierIcon step={step} steps={steps} />
      </span>
      <h3 className="shop-card__name">{name}</h3>
      <div>
        <p className="shop-card__price">
          {t('billing.amount', { amount: formatNumber(pack.priceVnd, locale) })}
        </p>
        <p className="shop-card__unit">{t('billing.topup.vat')}</p>
      </div>
      <p className="shop-card__eyebrow">{eyebrow}</p>
      <p className="shop-card__text">{description}</p>
      <p className="shop-card__check">
        <TickIcon />
        <span>
          {t('billing.topup.creditLine', { credits: formatNumber(pack.credits, locale) })}
        </span>
      </p>
      {onChoose ? (
        <button
          type="button"
          className={`cortex-btn cortex-btn--${best ? 'primary' : 'secondary'}`}
          aria-busy={busy}
          disabled={locked}
          onClick={onChoose}
        >
          {busy ? t('billing.topup.creating') : t('billing.topup.choose', { name })}
        </button>
      ) : (
        <NotOpenButton name={name} />
      )}
    </li>
  );
}
