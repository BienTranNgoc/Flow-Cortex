import {
  authHeaders,
  getTopupCredit,
  unwrap,
  type TransactionDetailResponse,
} from '@flow-cortex/api-client';
import { useQuery } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useParams } from 'react-router-dom';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { formatDateTime, formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { paymentName } from './paymentName';
import { RefundBlock } from './RefundBlock';
import { StatusChip } from './StatusChip';
import { TestPaymentNotice } from './TestPaymentNotice';
import { TOPUPS_PATH } from './topups';
import { resultPath } from './useCheckout';
import { usePlans } from './usePlans';
import { useTopupsAvailable } from './useTopups';
import { useTransaction } from './useTransactions';
import './billing.css';
import './checkout.css';
import './topups.css';

const HISTORY_PATH = '/billing/transactions';
const TEST_PROVIDER = 'test';
const CODED_EVENTS: ReadonlySet<string> = new Set(['payment_failed', 'payment_expired']);
const EVENT_TIME_FORMAT: Intl.DateTimeFormatOptions = { dateStyle: 'medium', timeStyle: 'medium' };

/** One payment: its facts above the ordered timeline, with the provider code of a failed or expired outcome. */
export function TransactionDetailPage() {
  const { t } = useTranslation();
  const { transactionId = '' } = useParams();
  const lookup = useTransaction(transactionId);
  const notFound = lookup.data?.kind === 'notFound';

  return (
    <div className="billing-page billing-detail">
      {!notFound && (
        <Link to={HISTORY_PATH} className="action-link billing-detail__back">
          {t('billing.detail.back')}
        </Link>
      )}
      <PageHeading
        breadcrumbs={[
          { label: t('billing.detail.back'), to: HISTORY_PATH },
          { label: t('billing.detail.title') },
        ]}
        title={t('billing.detail.title')}
        actions={lookup.data?.kind === 'found' && <Status transaction={lookup.data.transaction} />}
      />

      <section aria-busy={lookup.isPending}>
        {lookup.isPending && <Skeleton shape="card" count={1} />}
        {lookup.isError && (
          <StatusBlock
            kind="error"
            message={t('billing.detail.loadError')}
            action={{ label: t('billing.detail.retry'), onClick: () => void lookup.refetch() }}
          />
        )}
        {notFound && (
          <StatusBlock
            kind="empty"
            message={t('billing.detail.notFound')}
            action={{ label: t('billing.detail.back'), to: HISTORY_PATH }}
          />
        )}
        {lookup.data?.kind === 'found' && (
          <>
            {lookup.data.transaction.provider === TEST_PROVIDER && <TestPaymentNotice />}
            <TransactionDetails transaction={lookup.data.transaction} />
          </>
        )}
      </section>
    </div>
  );
}

/** What the payment buys and, once money arrived, where that credit is. */
function Credits({ of }: Readonly<{ of: TransactionDetailResponse }>) {
  const { t } = useTranslation();
  return (
    <>
      {t('billing.checkout.credits', { amount: formatNumber(of.credits ?? 0, activeLocale()) })}
      {of.creditStatus && (
        <span className="billing-detail__credit-status">
          {t(`billing.detail.creditStatus.${of.creditStatus}`)}
        </span>
      )}
    </>
  );
}

/** The credits an upgrade moved over from the old plan; undefined while unknown. */
function useCarriedOver(paymentId: string, enabled: boolean): number | undefined {
  const query = useQuery({
    queryKey: ['billing', 'topup-credit', paymentId],
    queryFn: () => unwrap(getTopupCredit(paymentId, authHeaders())),
    enabled,
  });
  return query.data?.carriedOver ?? undefined;
}

function Status({ transaction }: Readonly<{ transaction: TransactionDetailResponse }>) {
  const { t } = useTranslation();
  return (
    <>
      <StatusChip status={transaction.status} late={transaction.late} />
      {transaction.simulated && (
        <span className="status-pill status-pill--draft">{t('billing.topup.test')}</span>
      )}
    </>
  );
}

function TransactionDetails({ transaction }: Readonly<{ transaction: TransactionDetailResponse }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const none = t('billing.none');
  const { credits, simulated } = transaction;
  const topups = useTopupsAvailable();
  const { planId } = transaction;
  const plans = usePlans(undefined, planId != null);
  // A plan payment that no longer fits added nothing and waits for a person.
  const held = planId != null && transaction.creditStatus === 'held';
  const carried = useCarriedOver(
    transaction.id,
    planId != null && transaction.status === 'succeeded' && !held,
  );
  const dateTime = (value: string) => (
    <time dateTime={value}>{formatDateTime(value, locale, EVENT_TIME_FORMAT)}</time>
  );

  const facts: readonly { key: string; label?: string; value: ReactNode }[] = [
    { key: 'description', value: paymentName(transaction, plans.data, t, locale) },
    { key: 'kind', value: t(`billing.kind.${transaction.kind}`) },
    {
      key: 'amount',
      value: t('billing.amount', { amount: formatNumber(transaction.amountVnd, locale) }),
    },
    ...(simulated && credits != null
      ? [
          {
            key: 'credits',
            value:
              transaction.status === 'succeeded'
                ? t('billing.topup.plus', { credits: formatNumber(credits, locale) })
                : formatNumber(0, locale),
          },
        ]
      : []),
    ...(held ? [{ key: 'credits', value: t('billing.detail.creditStatus.held') }] : []),
    ...(carried
      ? [
          {
            key: 'carried',
            label: t('billing.plans.confirm.carry'),
            value: t('billing.topup.plus', { credits: formatNumber(carried, locale) }),
          },
        ]
      : []),
    { key: 'status', value: <Status transaction={transaction} /> },
    ...(!simulated && credits != null
      ? [
          {
            key: 'credits',
            label: t('billing.checkout.fact.credits'),
            value: <Credits of={transaction} />,
          },
        ]
      : []),
    { key: 'openedAt', value: dateTime(transaction.openedAt) },
    { key: 'paidAt', value: transaction.succeededAt ? dateTime(transaction.succeededAt) : none },
    {
      key: 'payType',
      value: simulated ? t('billing.topup.payType') : (transaction.providerPayType ?? none),
    },
    { key: 'orderRef', value: transaction.orderRef },
    { key: 'providerTransactionId', value: transaction.providerTransactionId ?? none },
  ];

  return (
    <div className="billing-detail__grid">
      <div>
        <section className="page-card billing-detail__facts" aria-labelledby="billing-facts-title">
          <h2 className="page-section__title" id="billing-facts-title">
            {t('billing.detail.factsLabel')}
          </h2>
          <dl className="billing-facts">
            {facts.map((fact) => (
              <div key={fact.key} className="billing-facts__item">
                <dt>{fact.label ?? t(`billing.detail.fact.${fact.key}`)}</dt>
                <dd>{fact.value}</dd>
              </div>
            ))}
          </dl>
          {held && <p className="topup-note">{t('billing.plans.paid.held')}</p>}
          {topups && simulated && transaction.status === 'pending' && (
            <div className="topup-actions">
              <Link
                to={`${TOPUPS_PATH}/${transaction.id}`}
                className="cortex-btn cortex-btn--primary"
              >
                {t('billing.topup.continuePayment')}
              </Link>
            </div>
          )}
          <nav className="checkout-actions" aria-label={t('billing.result.next')}>
            {!simulated && transaction.status === 'pending' && credits != null && (
              <Link to={resultPath(transaction.orderRef)} className="action-link">
                {t('billing.detail.openOrder')}
              </Link>
            )}
            <Link to={`${HISTORY_PATH}/${transaction.id}/terms`} className="action-link">
              {t('billing.terms.link')}
            </Link>
          </nav>
        </section>
        {!simulated && <RefundBlock transactionId={transaction.id} />}
      </div>

      <section className="page-card billing-timeline" aria-labelledby="billing-timeline-title">
        <h2 id="billing-timeline-title" className="billing-timeline__title">
          {t('billing.detail.timeline.title')}
        </h2>
        {transaction.timeline.length === 0 ? (
          <p className="billing-timeline__empty">{t('billing.detail.timeline.empty')}</p>
        ) : (
          <ol className="billing-timeline__list">
            {transaction.timeline
              .slice()
              .reverse()
              .map((event) => (
                <li key={`${event.at}-${event.kind}`} className="billing-timeline__item">
                  <span className="billing-timeline__label">
                    {t(`billing.detail.timeline.${event.kind}`)}
                  </span>
                  {CODED_EVENTS.has(event.kind) && event.code && (
                    <span className="billing-timeline__code">
                      {t('billing.detail.timeline.code', { code: event.code })}
                    </span>
                  )}
                  <span className="billing-timeline__time">{dateTime(event.at)}</span>
                </li>
              ))}
          </ol>
        )}
      </section>
    </div>
  );
}
