import type { TestPaymentRequestChoice } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { Navigate, useNavigate, useParams } from 'react-router-dom';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { problemDetailOf } from '../../lib/problemMessage';
import { OrderFacts } from './OrderFacts';
import { TestPaymentNotice } from './TestPaymentNotice';
import { TOPUP_ENTRY_PATH } from './topups';
import {
  isOrderClosed,
  orderRefOf,
  resultPath,
  useAnswerTestPayment,
  useCheckoutOrder,
} from './useCheckout';
import './billing.css';
import './checkout.css';

/** The test gateway's payment page: pay, fail or cancel an order with no real money. */
export function TestGatewayPage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const orderRef = orderRefOf(useParams().orderRef);
  const lookup = useCheckoutOrder(orderRef);
  const answer = useAnswerTestPayment(orderRef);
  const order = lookup.data?.kind === 'found' ? lookup.data.order : undefined;

  const choose = (choice: TestPaymentRequestChoice) => {
    const showResult = () => void navigate(resultPath(orderRef), { replace: true });
    answer.mutate(choice, {
      onSuccess: showResult,
      onError: (error) => {
        if (isOrderClosed(error)) showResult();
      },
    });
  };

  if (order && order.state !== 'WAITING') {
    return <Navigate to={resultPath(orderRef)} replace />;
  }
  return (
    <div className="billing-page checkout-page">
      <PageHeading title={t('billing.testGateway.title')} />
      <TestPaymentNotice />
      {orderRef !== '' && lookup.isPending && <Skeleton shape="card" count={1} />}
      {lookup.isError && !order && (
        <StatusBlock
          kind="error"
          message={t('billing.checkout.loadError')}
          action={{ label: t('billing.checkout.retry'), onClick: () => void lookup.refetch() }}
        />
      )}
      {(orderRef === '' ||
        lookup.data?.kind === 'notFound' ||
        order?.testPayment === false) && (
        <StatusBlock
          kind="empty"
          message={t('billing.checkout.notFound')}
          action={{ label: t('billing.checkout.back'), to: TOPUP_ENTRY_PATH }}
        />
      )}
      {order?.testPayment && (
        <section className="page-card" aria-label={t('billing.testGateway.orderLabel')}>
          <OrderFacts order={order} />
          {answer.isError && !isOrderClosed(answer.error) && (
            <p className="billing-field__error" role="alert">
              {problemDetailOf(answer.error) ?? t('billing.testGateway.error')}
            </p>
          )}
          <button
            type="button"
            className="primary-button"
            disabled={answer.isPending}
            onClick={() => choose('PAY')}
          >
            {t(answer.isPending ? 'billing.testGateway.sending' : 'billing.testGateway.pay')}
          </button>
          <div className="checkout-actions">
            <button type="button" disabled={answer.isPending} onClick={() => choose('FAIL')}>
              {t('billing.testGateway.fail')}
            </button>
            <button type="button" disabled={answer.isPending} onClick={() => choose('CANCEL')}>
              {t('billing.testGateway.cancel')}
            </button>
          </div>
        </section>
      )}
    </div>
  );
}
