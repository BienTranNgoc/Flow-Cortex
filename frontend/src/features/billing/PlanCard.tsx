import type { PlanItem } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { NotOpenButton } from './NotOpenButton';
import { localized, monthlyCycle } from './plans';
import { TickIcon, TierIcon } from './ShopIcons';

export type PlanAction =
  | { readonly kind: 'inUse' }
  | { readonly kind: 'none' }
  | { readonly kind: 'notOpen' }
  | {
      readonly kind: 'buy';
      readonly press: () => void;
      readonly lower: boolean;
      readonly busy: boolean;
    }
  | {
      readonly kind: 'renew';
      readonly press: () => void;
      readonly held: boolean;
      readonly busy: boolean;
    };

/** What a card says on the renewal page, beside the running plan. */
export interface Renewal {
  readonly held: boolean;
  readonly relation?: string | undefined;
  readonly differences?: readonly string[] | undefined;
}

/** How many features a renewal card keeps: the choice there is about price and credits. */
const RENEWAL_FEATURES = 2;

/** Cheaper per credit at the prices shown, compared without dividing. */
function cheaperPerCredit(plan: PlanItem, other: PlanItem): boolean {
  const mine = monthlyCycle(plan);
  const theirs = monthlyCycle(other);
  if (!mine || !theirs) return false;
  const price = mine.sale?.priceVnd ?? mine.priceVnd;
  const otherPrice = theirs.sale?.priceVnd ?? theirs.priceVnd;
  return price * theirs.includedCreditsPerMonth < otherPrice * mine.includedCreditsPerMonth;
}

export function PlanCard({
  plan,
  step,
  steps,
  compared,
  action,
  renewal,
}: Readonly<{
  plan: PlanItem;
  step: number;
  steps: number;
  compared?: PlanItem | undefined;
  action: PlanAction;
  renewal?: Renewal;
}>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const cycle = monthlyCycle(plan);
  if (!cycle) return null;

  const paid = cycle.priceVnd > 0;
  const { sale } = cycle;
  const name = localized(locale, plan.name, plan.nameEn);
  const campaign = sale && localized(locale, sale.campaign.name, sale.campaign.nameEn);
  const { vi, en } = plan.marketingFeatures;
  const allFeatures = locale === 'en' && en.length > 0 ? en : vi;
  const features = renewal ? allFeatures.slice(0, RENEWAL_FEATURES) : allFeatures;
  const amount = (value: number) => t('billing.amount', { amount: formatNumber(value, locale) });
  const popular = !renewal && plan.isPopular;
  const badge =
    (popular && t('billing.plans.popular')) || (renewal?.held && t('billing.plans.renew.badge'));
  const cheaper =
    popular && compared && compared.id !== plan.id && cheaperPerCredit(plan, compared)
      ? compared
      : undefined;

  return (
    <li className="shop-card" data-popular={badge ? true : undefined}>
      {badge && <span className="shop-card__badge">{badge}</span>}
      <div className="shop-card__top">
        <span className="shop-card__icon" aria-hidden="true">
          <TierIcon step={step} steps={steps} />
        </span>
        {!renewal && sale && <span className="shop-sale">{campaign}</span>}
        {renewal?.relation && (
          <span className="status-pill status-pill--draft">{renewal.relation}</span>
        )}
      </div>
      <h3 className="shop-card__name">{paid ? t('billing.plans.planName', { name }) : name}</h3>
      <p className="shop-card__text">{localized(locale, plan.taglineVi, plan.taglineEn)}</p>
      <div>
        <p className="shop-card__was">
          {sale && (
            <>
              <span className="visually-hidden">
                {t('billing.plans.was', { amount: amount(cycle.priceVnd) })}
              </span>
              <s aria-hidden="true">{amount(cycle.priceVnd)}</s>
              <span
                className="shop-sale"
                role="img"
                aria-label={t('billing.plans.percentOff', { percent: sale.percent, campaign })}
              >
                -{sale.percent}%
              </span>
            </>
          )}
        </p>
        <p className="shop-card__price">{amount(sale?.priceVnd ?? cycle.priceVnd)}</p>
        {paid && (
          <p className="shop-card__unit shop-card__unit--lines">{t('billing.plans.unit')}</p>
        )}
      </div>
      <div>
        {paid && (
          <p className="shop-card__check">
            <TickIcon />
            <span>
              {t('billing.plans.perMonth', {
                credits: formatNumber(cycle.includedCreditsPerMonth, locale),
              })}
            </span>
          </p>
        )}
        {cheaper && (
          <p className="shop-card__check">
            <TickIcon />
            <span>
              {t('billing.plans.cheaper', {
                name: localized(locale, cheaper.name, cheaper.nameEn),
              })}
            </span>
          </p>
        )}
        {renewal?.differences && (
          <div className="shop-card__compare">
            <strong>{t('billing.plans.renew.compare')}</strong>
            {renewal.differences.map((line) => (
              <p key={line}>{line}</p>
            ))}
          </div>
        )}
      </div>
      <ul className="shop-card__features">
        {features.map((feature) => (
          <li key={feature}>
            <TickIcon />
            <span>{feature}</span>
          </li>
        ))}
      </ul>
      {action.kind === 'inUse' && (
        <button type="button" className="cortex-btn cortex-btn--secondary" disabled>
          {t('billing.plans.current')}
        </button>
      )}
      {action.kind === 'none' && <span />}
      {action.kind === 'notOpen' && <NotOpenButton name={name} />}
      {action.kind === 'buy' && (
        <button
          type="button"
          className={`cortex-btn cortex-btn--${plan.isPopular && !action.lower ? 'primary' : 'secondary'}`}
          aria-busy={action.busy}
          aria-label={action.lower ? t('billing.plans.chooseNamed', { name }) : undefined}
          onClick={action.press}
        >
          {action.lower && t('billing.plans.choose')}
          {!action.lower && action.busy && t('billing.topup.creating')}
          {!action.lower && !action.busy && t('billing.plans.upgradeTo', { name })}
        </button>
      )}
      {action.kind === 'renew' && (
        <button
          type="button"
          className={`cortex-btn cortex-btn--${action.held ? 'primary' : 'secondary'}`}
          aria-busy={action.busy}
          aria-label={
            action.held || action.busy ? undefined : t('billing.plans.chooseNamed', { name })
          }
          onClick={action.press}
        >
          {action.busy && t('billing.topup.creating')}
          {!action.busy && t(action.held ? 'billing.plans.renew.keep' : 'billing.plans.choose')}
        </button>
      )}
    </li>
  );
}
