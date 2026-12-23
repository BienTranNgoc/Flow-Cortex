import {
  ListMemberCreditLedgerType,
  type MemberCreditLedgerItem,
} from '@flow-cortex/api-client';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { Timestamp } from '../../app/AdminList';
import { EmptyState } from '../../app/EmptyState';
import { can } from '../../app/permissions';
import { TableRegion } from '../../app/TableRegion';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { useMeQuery } from '../auth/useAuth';
import { isRangeReversed } from '../runs/dayRange';
import { useMemberCreditLedger, type LedgerFilters } from './useMemberCredits';

const TYPES = Object.values(ListMemberCreditLedgerType);
const NO_FILTERS: LedgerFilters = { type: '', from: '', to: '' };
const SIGNED: Intl.NumberFormatOptions = { signDisplay: 'exceptZero' };

/** A member's ledger with who made each adjustment and why, which the member never sees. */
export function MemberCreditLedger({ userId }: Readonly<{ userId: string }>) {
  const { t } = useTranslation();
  const ids = useId();
  const [filters, setFilters] = useState<LedgerFilters>(NO_FILTERS);
  const ledger = useMemberCreditLedger(userId, filters);
  const rows = ledger.data?.pages.flatMap((page) => page.items) ?? [];
  const reversed = isRangeReversed(filters.from, filters.to);
  const filtered = filters.type !== '' || filters.from !== '' || filters.to !== '';
  const change = (patch: Partial<LedgerFilters>) => setFilters((now) => ({ ...now, ...patch }));

  return (
    <section className="cortex-admin-panel" aria-labelledby={`${ids}-title`}>
      <header className="cortex-admin-section-heading">
        <div>
          <h2 id={`${ids}-title`}>{t('credits.ledger.title')}</h2>
          <p>{t('credits.ledger.hint')}</p>
        </div>
      </header>
      <div className="cortex-admin-toolbar" role="search" aria-label={t('credits.ledger.filters')}>
        <div className="cortex-admin-field">
          <label htmlFor={`${ids}-type`}>{t('credits.ledger.columns.type')}</label>
          <select
            id={`${ids}-type`}
            value={filters.type}
            onChange={(event) =>
              change({ type: TYPES.find((type) => type === event.target.value) ?? '' })
            }
          >
            <option value="">{t('credits.ledger.allTypes')}</option>
            {TYPES.map((type) => (
              <option key={type} value={type}>
                {t(`credits.type.${type}`)}
              </option>
            ))}
          </select>
        </div>
        <div className="cortex-admin-field">
          <label htmlFor={`${ids}-from`}>{t('credits.ledger.from')}</label>
          <input
            id={`${ids}-from`}
            type="date"
            value={filters.from}
            max={filters.to || undefined}
            aria-invalid={reversed}
            onChange={(event) => change({ from: event.target.value })}
          />
        </div>
        <div className="cortex-admin-field">
          <label htmlFor={`${ids}-to`}>{t('credits.ledger.to')}</label>
          <input
            id={`${ids}-to`}
            type="date"
            value={filters.to}
            min={filters.from || undefined}
            aria-invalid={reversed}
            onChange={(event) => change({ to: event.target.value })}
          />
        </div>
        {filtered && (
          <button
            type="button"
            className="cortex-admin-btn cortex-admin-btn--ghost"
            onClick={() => setFilters(NO_FILTERS)}
          >
            {t('credits.ledger.clear')}
          </button>
        )}
      </div>

      {reversed && (
        <p className="cortex-admin-form-error" role="alert">
          {t('credits.ledger.reversed')}
        </p>
      )}
      {!reversed && ledger.isPending && (
        <output className="cortex-admin-loading">{t('credits.ledger.loading')}</output>
      )}
      {!reversed && ledger.isError && rows.length === 0 && (
        <div className="cortex-admin-error">
          <p role="alert">{t('credits.ledger.loadError')}</p>
          <button type="button" className="cortex-admin-btn" onClick={() => void ledger.refetch()}>
            {t('credits.retry')}
          </button>
        </div>
      )}
      {ledger.isSuccess && rows.length === 0 && (
        <EmptyState title={t(filtered ? 'credits.ledger.noMatch' : 'credits.ledger.empty')} />
      )}
      {!reversed && rows.length > 0 && (
        <TableRegion label={t('credits.ledger.title')} busy={ledger.isFetching}>
          <table className="cortex-admin-table">
            <thead>
              <tr>
                <th scope="col">{t('credits.ledger.columns.time')}</th>
                <th scope="col">{t('credits.ledger.columns.type')}</th>
                <th scope="col">{t('credits.ledger.columns.amount')}</th>
                <th scope="col">{t('credits.ledger.columns.run')}</th>
                <th scope="col">{t('credits.ledger.columns.actor')}</th>
                <th scope="col">{t('credits.ledger.columns.reason')}</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((row) => (
                <LedgerRow key={row.id} row={row} />
              ))}
            </tbody>
          </table>
        </TableRegion>
      )}
      {ledger.isFetchNextPageError && (
        <p className="cortex-admin-form-error" role="alert">
          {t('credits.ledger.loadMoreError')}
        </p>
      )}
      {!reversed && ledger.hasNextPage && (
        <button
          type="button"
          className="cortex-admin-btn"
          disabled={ledger.isFetchingNextPage}
          onClick={() => void ledger.fetchNextPage()}
        >
          {t(ledger.isFetchingNextPage ? 'credits.ledger.loadingMore' : 'credits.ledger.loadMore')}
        </button>
      )}
    </section>
  );
}

function LedgerRow({ row }: Readonly<{ row: MemberCreditLedgerItem }>) {
  const { t } = useTranslation();
  const canOpenRun = can(useMeQuery().data, 'workflow.run.view');
  const adjustment = row.type === 'ADJUSTMENT';
  return (
    <tr>
      <td data-label={t('credits.ledger.columns.time')}>
        <Timestamp value={row.createdAt} />
      </td>
      <td data-label={t('credits.ledger.columns.type')}>{t(`credits.type.${row.type}`)}</td>
      <td data-label={t('credits.ledger.columns.amount')} className="member-credits__amount">
        {formatNumber(row.amount, activeLocale(), SIGNED)}
      </td>
      <td data-label={t('credits.ledger.columns.run')}>
        {row.runId && canOpenRun ? (
          <Link className="cortex-admin-link" to={`/runs/${row.runId}`}>
            {t('credits.ledger.openRun')}
          </Link>
        ) : (
          (row.runId ?? '—')
        )}
      </td>
      <td data-label={t('credits.ledger.columns.actor')}>
        {adjustment ? (row.actorEmail ?? t('credits.ledger.deletedAccount')) : '—'}
      </td>
      <td data-label={t('credits.ledger.columns.reason')} className="member-credits__reason">
        {row.reason ?? '—'}
      </td>
    </tr>
  );
}
