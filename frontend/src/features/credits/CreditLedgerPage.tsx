import type { CreditLedgerItem } from '@flow-cortex/api-client';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { useFeaturesQuery } from '../../app/useFeatures';
import { formatDateTime } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { BillingHubHeader } from '../billing/BillingHubHeader';
import '../billing/billing.css';
import { BillingBanner } from './BillingBanner';
import './CreditLedgerPage.css';
import { formatSignedCredits } from './formatCredits';
import { isFiltered, isReversed, LEDGER_TYPES, NO_FILTERS, type LedgerFilters } from './ledgerRules';
import { useCreditLedger } from './useCreditLedger';

const COLUMNS = ['date', 'description', 'kind', 'amount'] as const;
const CREATED_AT_FORMAT: Intl.DateTimeFormatOptions = { dateStyle: 'medium', timeStyle: 'short' };

/** Everything that added or took the member's credit, newest first, by day and type. */
export function CreditLedgerPage() {
  const { t } = useTranslation();
  const typeId = useId();
  const fromId = useId();
  const toId = useId();
  const reversedId = useId();
  const [filters, setFilters] = useState<LedgerFilters>(NO_FILTERS);
  const features = useFeaturesQuery();
  const creditsOn = features.data?.credits === true;
  const ledger = useCreditLedger(filters, creditsOn);
  const rows = ledger.data?.pages.flatMap((page) => page.items) ?? [];
  const reversed = isReversed(filters);
  const filtered = isFiltered(filters);
  const change = (patch: Partial<LedgerFilters>) => setFilters((now) => ({ ...now, ...patch }));

  if (!creditsOn) {
    return (
      <div className="billing-page">
        <BillingHubHeader />
        {features.isPending && <Skeleton shape="row" count={5} />}
        {features.isError && (
          <StatusBlock
            kind="error"
            message={t('credits.ledger.loadError')}
            action={{ label: t('credits.ledger.retry'), onClick: () => void features.refetch() }}
          />
        )}
        {features.isSuccess && <StatusBlock kind="empty" message={t('credits.ledger.turnedOff')} />}
      </div>
    );
  }

  return (
    <div className="billing-page">
      <BillingHubHeader />
      <BillingBanner />

      <div
        className="billing-toolbar credit-ledger__filters"
        role="search"
        aria-label={t('credits.ledger.filters.label')}
      >
        <div className="billing-field">
          <label htmlFor={typeId}>{t('credits.ledger.filters.type')}</label>
          <select
            id={typeId}
            value={filters.type}
            onChange={(event) =>
              change({ type: LEDGER_TYPES.find((type) => type === event.target.value) ?? '' })
            }
          >
            <option value="">{t('credits.ledger.filters.allTypes')}</option>
            {LEDGER_TYPES.map((type) => (
              <option key={type} value={type}>
                {t(`credits.ledger.type.${type}`)}
              </option>
            ))}
          </select>
        </div>
        <div className="billing-field" data-invalid={reversed}>
          <label htmlFor={fromId}>{t('credits.ledger.filters.from')}</label>
          <input
            id={fromId}
            type="date"
            value={filters.from}
            max={filters.to || undefined}
            aria-invalid={reversed}
            aria-describedby={reversed ? reversedId : undefined}
            onChange={(event) => change({ from: event.target.value })}
          />
        </div>
        <div className="billing-field" data-invalid={reversed}>
          <label htmlFor={toId}>{t('credits.ledger.filters.to')}</label>
          <input
            id={toId}
            type="date"
            value={filters.to}
            min={filters.from || undefined}
            aria-invalid={reversed}
            aria-describedby={reversed ? reversedId : undefined}
            onChange={(event) => change({ to: event.target.value })}
          />
        </div>
        {filtered && (
          <button type="button" onClick={() => setFilters(NO_FILTERS)}>
            {t('credits.ledger.filters.clear')}
          </button>
        )}
      </div>

      {reversed ? (
        <p id={reversedId} className="billing-field__error" role="alert">
          {t('credits.ledger.filters.reversed')}
        </p>
      ) : (
        <section aria-busy={ledger.isFetching} className="billing-list">
          {ledger.isPending && <Skeleton shape="row" count={5} />}
          {ledger.isError && rows.length === 0 && (
            <StatusBlock
              kind="error"
              message={t('credits.ledger.loadError')}
              action={{ label: t('credits.ledger.retry'), onClick: () => void ledger.refetch() }}
            />
          )}
          {ledger.isSuccess && rows.length === 0 && (
            <StatusBlock
              kind="empty"
              message={t(filtered ? 'credits.ledger.noMatch' : 'credits.ledger.empty')}
            />
          )}
          {rows.length > 0 && <LedgerTable rows={rows} />}
          {ledger.isError && rows.length > 0 && (
            <p className="billing-field__error" role="alert">
              {t('credits.ledger.loadMoreError')}
            </p>
          )}
          {ledger.hasNextPage && (
            <button
              type="button"
              className="credit-ledger__more"
              disabled={ledger.isFetchingNextPage}
              onClick={() => void ledger.fetchNextPage()}
            >
              {t(ledger.isFetchingNextPage ? 'credits.ledger.loadingMore' : 'credits.ledger.loadMore')}
            </button>
          )}
        </section>
      )}
    </div>
  );
}

function LedgerTable({ rows }: Readonly<{ rows: readonly CreditLedgerItem[] }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  return (
    /* The roles are stated because below 768px CSS makes each row a card, which drops native table semantics in some browsers. */
    <table className="billing-table" role="table" aria-label={t('credits.ledger.tableLabel')}>
      <thead role="rowgroup">
        <tr role="row">
          {COLUMNS.map((column) => (
            <th key={column} role="columnheader" scope="col" data-column={column}>
              {t(`credits.ledger.column.${column}`)}
            </th>
          ))}
        </tr>
      </thead>
      <tbody role="rowgroup">
        {rows.map((row) => (
          <tr key={row.id} role="row" className="billing-row">
            <td role="cell" data-column="date">
              <time dateTime={row.createdAt}>
                {formatDateTime(row.createdAt, locale, CREATED_AT_FORMAT)}
              </time>
            </td>
            <td role="cell" data-column="description">
              {t(`credits.ledger.type.${row.type}`)}
            </td>
            <td role="cell" data-column="kind">
              {row.runId ? (
                <Link to={`/runs/${row.runId}`} className="action-link">
                  {t('credits.ledger.openRun')}
                </Link>
              ) : (
                t('credits.ledger.noRun')
              )}
            </td>
            <td role="cell" data-column="amount">
              {formatSignedCredits(row.amount, locale)}
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
