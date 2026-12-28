import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { formatDateTime, formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { BillingHubHeader } from './BillingHubHeader';
import { paymentName } from './paymentName';
import { formatPlanDay, PLANS_PATH } from './plans';
import { StatusChip } from './StatusChip';
import { TOPUP_ENTRY_PATH } from './topups';
import { usePlans } from './usePlans';
import { useRunningPlan } from './useRunningPlan';
import { useTopupsAvailable } from './useTopups';
import { useTransactionList } from './useTransactions';
import './billing.css';

const COLUMNS = ['date', 'description', 'kind', 'amount', 'status'] as const;
const OPENED_AT_FORMAT: Intl.DateTimeFormatOptions = { dateStyle: 'medium', timeStyle: 'short' };

/** The member's payments, newest first, 20 a page, with a switch to keep only the settled ones. */
export function PaymentHistoryPage() {
  const { t } = useTranslation();
  const locale = activeLocale();
  const [page, setPage] = useState(0);
  const [settled, setSettled] = useState(false);
  const list = useTransactionList(page, settled);

  const rows = list.data?.data ?? [];
  const total = list.data?.meta.total ?? 0;
  const size = list.data?.meta.size ?? 1;
  const pages = Math.max(1, Math.ceil(total / size));
  const refreshing = list.isPlaceholderData || list.isFetching;
  const plans = usePlans(
    undefined,
    rows.some((row) => row.planId),
  );
  // Without a paid plan there is nothing to top up yet, so an empty list leads to the plans.
  const topupOpen = useTopupsAvailable();
  const running = useRunningPlan();
  const start = running.data?.plan
    ? { label: t('billing.topup.tab'), to: TOPUP_ENTRY_PATH }
    : { label: t('billing.plans.tab'), to: PLANS_PATH };

  const onSettledChange = (next: boolean) => {
    setSettled(next);
    setPage(0);
  };

  return (
    <div className="billing-page">
      <BillingHubHeader />

      <div className="billing-toolbar">
        <label className="billing-switch">
          <input
            type="checkbox"
            role="switch"
            checked={settled}
            onChange={(event) => onSettledChange(event.target.checked)}
          />
          <span>{t('billing.history.settledOnly')}</span>
        </label>
        {list.isSuccess && (
          <span className="billing-toolbar__count">
            {t('billing.history.visibleCount', {
              shown: formatNumber(rows.length, locale),
              total: formatNumber(total, locale),
            })}
          </span>
        )}
      </div>

      <section aria-busy={refreshing} className="billing-list">
        {list.isPending && <Skeleton shape="row" count={5} />}
        {list.isError && (
          <StatusBlock
            kind="error"
            message={t('billing.history.loadError')}
            action={{ label: t('billing.history.retry'), onClick: () => void list.refetch() }}
          />
        )}
        {list.isSuccess && total === 0 && (
          <StatusBlock
            kind="empty"
            message={t(settled ? 'billing.history.emptySettled' : 'billing.history.empty')}
            action={topupOpen && !settled ? start : undefined}
          />
        )}
        {list.isSuccess && total > 0 && (
          <>
            {/* The roles are stated because below 768px CSS makes each row a card, which drops native table semantics in some browsers. */}
            <table
              className="billing-table"
              role="table"
              aria-label={t('billing.history.tableLabel')}
            >
              <thead
                /* NOSONAR: explicit table roles kept because billing.css sets the table and rows to display:block/grid below 768px, which drops native table semantics in WebKit */ role="rowgroup"
              >
                <tr role="row">
                  {COLUMNS.map((column) => (
                    <th key={column} role="columnheader" scope="col" data-column={column}>
                      {t(`billing.history.column.${column}`)}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody
                /* NOSONAR: explicit table roles kept because billing.css sets the table and rows to display:block/grid below 768px, which drops native table semantics in WebKit */ role="rowgroup"
              >
                {rows.map((row) => (
                  <tr key={row.id} role="row" className="billing-row">
                    <td
                      /* NOSONAR: explicit table roles kept (see the comment above the table) */ role="cell"
                      data-column="date"
                    >
                      <time dateTime={row.openedAt}>
                        {formatDateTime(row.openedAt, locale, OPENED_AT_FORMAT)}
                      </time>
                    </td>
                    <td
                      /* NOSONAR: explicit table roles kept (see the comment above the table) */ role="cell"
                      data-column="description"
                    >
                      <Link to={`/billing/transactions/${row.id}`} className="billing-row__link">
                        {paymentName(row, plans.data, t, locale)}
                      </Link>
                    </td>
                    <td
                      /* NOSONAR: explicit table roles kept (see the comment above the table) */ role="cell"
                      data-column="kind"
                    >
                      {t(`billing.kind.${row.kind}`)}
                    </td>
                    <td
                      /* NOSONAR: explicit table roles kept (see the comment above the table) */ role="cell"
                      data-column="amount"
                    >
                      {t('billing.amount', { amount: formatNumber(row.amountVnd, locale) })}
                      {row.simulated && row.credits != null && row.status === 'succeeded' && (
                        <span className="billing-row__credits">
                          {row.planStartsAt
                            ? t('billing.detail.plusLater', {
                                credits: formatNumber(row.credits, locale),
                                date: formatPlanDay(row.planStartsAt, locale),
                              })
                            : t('billing.topup.plus', {
                                credits: formatNumber(row.credits, locale),
                              })}
                        </span>
                      )}
                    </td>
                    <td
                      /* NOSONAR: explicit table roles kept (see the comment above the table) */ role="cell"
                      data-column="status"
                    >
                      <StatusChip status={row.status} late={row.late} />
                      {row.simulated && (
                        <>
                          {' '}
                          <span className="status-pill status-pill--draft">
                            {t('billing.topup.test')}
                          </span>
                        </>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>

            <nav className="billing-pagination" aria-label={t('billing.history.pagination.label')}>
              <button
                type="button"
                disabled={page === 0}
                onClick={() => setPage((current) => Math.max(0, current - 1))}
              >
                {t('billing.history.pagination.previous')}
              </button>
              <span className="billing-pagination__position" aria-live="polite">
                {t('billing.history.pagination.position', { page: page + 1, pages })}
              </span>
              <button
                type="button"
                disabled={page + 1 >= pages}
                onClick={() => setPage((current) => current + 1)}
              >
                {t('billing.history.pagination.next')}
              </button>
            </nav>
          </>
        )}
      </section>
    </div>
  );
}
