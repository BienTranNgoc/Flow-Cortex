import type { CheckoutOrderResponse } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { Link, useSearchParams } from 'react-router-dom';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { OrderFacts } from './OrderFacts';
import { TestPaymentNotice } from './TestPaymentNotice';
import { TOPUP_ENTRY_PATH } from './topups';
import { orderRefOf, useCheckoutOrder } from './useCheckout';
import './billing.css';
import './checkout.css';

const RETRYABLE: ReadonlySet<string> = new Set(['FAILED', 'CANCELLED', 'EXPIRED']);

/**
 * Where a payer lands after paying. The address only names the order; what a provider added to it is ignored
 * and the outcome is read from the server.
 */
export function CheckoutResultPage() {
  const { t } = useTranslation();
  const [params] = useSearchParams();
  const orderRef = orderRefOf(params.get('orderId'));
  const lookup = useCheckoutOrder(orderRef);

  return (
    <div className="billing-page checkout-page">
      <PageHeading title={t('billing.result.title')} />
      {orderRef !== '' && lookup.isPending && <Skeleton shape="card" count={1} />}
      {lookup.isError && !lookup.data && (
        <StatusBlock
          kind="error"
          message={t('billing.checkout.loadError')}
          action={{ label: t('billing.checkout.retry'), onClick: () => void lookup.refetch() }}
        />
      )}
      {(orderRef === '' || lookup.data?.kind === 'notFound') && (
        <StatusBlock
          kind="empty"
          message={t('billing.checkout.notFound')}
          action={{ label: t('billing.checkout.back'), to: TOPUP_ENTRY_PATH }}
        />
      )}
      {lookup.data?.kind === 'found' && <Outcome order={lookup.data.order} />}
    </div>
  );
}

function Outcome({ order }: Readonly<{ order: CheckoutOrderResponse }>) {
  const { t } = useTranslation();
  const outcome = order.state === 'PAID' && !order.credited ? 'CREDITING' : order.state;
  return (
    <>
      {order.testPayment && <TestPaymentNotice />}
      <section className="page-card checkout-result" data-state={order.state}>
        <div role="status" aria-live="polite">
          <h2 className="checkout-result__title">{t(`billing.result.${outcome}.title`)}</h2>
          <p className="checkout-result__text">{t(`billing.result.${outcome}.text`)}</p>
        </div>
        <OrderFacts order={order} />
        <nav className="checkout-actions" aria-label={t('billing.result.next')}>
          {order.payUrl?.startsWith('/') && (
            <Link to={order.payUrl} className="action-link">
              {t('billing.result.pay')}
            </Link>
          )}
          {order.payUrl && !order.payUrl.startsWith('/') && (
            <a href={order.payUrl} className="action-link">
              {t('billing.result.pay')}
            </a>
          )}
          {RETRYABLE.has(order.state) && (
            <Link to={TOPUP_ENTRY_PATH} className="action-link">
              {t('billing.result.again')}
            </Link>
          )}
          <Link to={`/billing/transactions/${order.transactionId}`} className="action-link">
            {t('billing.result.payment')}
          </Link>
          {order.state === 'PAID' && (
            <Link to="/billing/credits" className="action-link">
              {t('billing.result.ledger')}
            </Link>
          )}
        </nav>
      </section>
    </>
  );
}
