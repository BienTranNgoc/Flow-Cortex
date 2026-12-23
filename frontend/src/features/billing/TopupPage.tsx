import type { TopupPackageItem } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { Link, useSearchParams } from 'react-router-dom';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { useFeaturesQuery } from '../../app/useFeatures';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { BillingHubHeader } from './BillingHubHeader';
import { TopupOpenDialog } from './TopupOpenDialog';
import { bestValueId, safeReturnPath } from './topups';
import { useOpenTopup } from './useOpenTopup';
import { useTopupPackages, useTopupsAvailable } from './useTopups';
import './billing.css';
import './topups.css';

/** The credit packages; choosing one opens an order. */
export function TopupPage() {
  const { t } = useTranslation();
  const [params] = useSearchParams();
  const returnTo = safeReturnPath(params.get('returnTo'));
  const features = useFeaturesQuery();
  const available = useTopupsAvailable();
  const packages = useTopupPackages();
  const opener = useOpenTopup(returnTo);
  const off = (!features.isPending && !available) || opener.failure?.kind === 'off';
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

      {(packages.isPending || features.isPending) && (
        <div className="topup-grid" role="status" aria-label={t('billing.topup.loading')}>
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
      {packages.isSuccess && !features.isPending && rows.length === 0 && (
        <div className="status-block status-block--empty">
          <p className="status-block__message">{t('billing.topup.empty')}</p>
          {back}
        </div>
      )}
      {packages.isSuccess && !features.isPending && rows.length > 0 && (
        <>
          <div className="topup-head">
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
          <ul className="topup-grid">
            {rows.map((pack, index) => (
              <PackageCard
                key={pack.id}
                pack={pack}
                step={index + 1}
                steps={rows.length}
                best={pack.id === best}
                busy={opener.busyPackageId === pack.id}
                onChoose={off ? undefined : () => opener.open(pack.id)}
              />
            ))}
          </ul>
          <p className="topup-trust">{t('billing.topup.trust')}</p>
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
  onChoose,
}: Readonly<{
  pack: TopupPackageItem;
  step: number;
  steps: number;
  best: boolean;
  busy: boolean;
  onChoose: (() => void) | undefined;
}>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const copy = (vi: string | null, en: string | null) => (locale === 'en' && en) || vi;
  const name = copy(pack.name, pack.nameEn) ?? pack.name;
  const eyebrow = copy(pack.eyebrow, pack.eyebrowEn);
  const description = copy(pack.description, pack.descriptionEn);

  return (
    <li className="topup-card" data-best={best || undefined}>
      {best && <span className="topup-card__badge">{t('billing.topup.best')}</span>}
      <span className="topup-card__icon" aria-hidden="true">
        <svg width="22" height="22" viewBox="0 0 22 22">
          {Array.from({ length: steps }, (_, bar) => (
            <rect
              key={bar}
              x={2 + bar * (18 / steps)}
              y={15 - bar * (12 / steps)}
              width={18 / steps - 2}
              height={5 + bar * (12 / steps)}
              rx="1.5"
              fill="currentColor"
              opacity={bar < step ? 1 : 0.25}
            />
          ))}
        </svg>
      </span>
      <h3 className="topup-card__name">{name}</h3>
      <div>
        <p className="topup-card__price">
          {t('billing.amount', { amount: formatNumber(pack.priceVnd, locale) })}
        </p>
        <p className="topup-card__unit">{t('billing.topup.vat')}</p>
      </div>
      <p className="topup-card__eyebrow">{eyebrow}</p>
      <p className="topup-card__text">{description}</p>
      <p className="topup-card__credits">
        <svg width="14" height="14" viewBox="0 0 14 14" aria-hidden="true">
          <path d="M2 7.5 5.5 11 12 3.5" fill="none" stroke="currentColor" strokeWidth="2" />
        </svg>
        <span>
          {t('billing.topup.creditLine', { credits: formatNumber(pack.credits, locale) })}
        </span>
      </p>
      {onChoose ? (
        <button
          type="button"
          className={`cortex-btn cortex-btn--${best ? 'primary' : 'secondary'}`}
          aria-busy={busy}
          onClick={onChoose}
        >
          {busy ? t('billing.topup.creating') : t('billing.topup.choose', { name })}
        </button>
      ) : (
        <span />
      )}
    </li>
  );
}
