import type { CheckoutOrderResponse } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';

/** What an order buys, for how much, and its reference. */
export function OrderFacts({ order }: Readonly<{ order: CheckoutOrderResponse }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const facts = [
    ['credits', t('billing.checkout.credits', { amount: formatNumber(order.credits, locale) })],
    ['amount', t('billing.amount', { amount: formatNumber(order.amountVnd, locale) })],
    ['orderRef', order.orderRef],
  ] as const;
  return (
    <dl className="billing-facts">
      {facts.map(([key, value]) => (
        <div key={key} className="billing-facts__item">
          <dt>{t(`billing.checkout.fact.${key}`)}</dt>
          <dd>{value}</dd>
        </div>
      ))}
    </dl>
  );
}
