import { ListBatchesStatus, type BatchResponse } from '@flow-cortex/api-client';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useSearchParams } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { formatDateTime } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { BatchStatusPill } from './BatchStatusPill';
import { BATCHES_PAGE_SIZE, useBatchList } from './useBatches';
import './batches.css';

type Filter = 'all' | ListBatchesStatus;

/** The five batch statuses; `failed` is a row status and is never offered here. */
const FILTERS: readonly Filter[] = ['all', ...Object.values(ListBatchesStatus)];

function whenText(value: string): string {
  return formatDateTime(value, activeLocale(), { dateStyle: 'medium', timeStyle: 'short' });
}

function BatchRow({ item }: Readonly<{ item: BatchResponse }>) {
  const { t } = useTranslation();
  const name = item.name?.trim() || t('batches.list.unnamed');
  return (
    <li className="batch-page__row">
      <div className="batch-page__main">
        <Link
          className="batch-link batch-page__name"
          to={`/runs/batches/${item.id}`}
          aria-label={t('batches.list.open', { name })}
        >
          {name}
        </Link>
        <BatchStatusPill status={item.status} />
      </div>
      <p className="batch-page__meta">{t('batches.list.workflow', { name: item.workflowName })}</p>
      <p className="batch-page__meta">
        {t('batches.list.progress', { completed: item.completedRows, total: item.totalRows })}
      </p>
      <p className="batch-page__meta">
        {t('batches.list.createdAt', { when: whenText(item.createdAt) })}
      </p>
    </li>
  );
}

/**
 * `/runs/batches`: the member's batches, newest first, 20 per page, with a workflow filter taken
 * from the `workflowId` query parameter and a status filter of the five batch statuses.
 */
export function BatchesPage() {
  const { t } = useTranslation();
  const filterId = useId();
  const [params] = useSearchParams();
  const workflowId = params.get('workflowId') ?? undefined;
  const [filter, setFilter] = useState<Filter>('all');
  const [page, setPage] = useState(0);
  const list = useBatchList(workflowId, filter === 'all' ? undefined : filter, page);
  const data = list.data;
  const pages = data ? Math.max(1, Math.ceil(data.total / BATCHES_PAGE_SIZE)) : 1;

  function change(next: Filter) {
    setFilter(next);
    setPage(0);
  }

  let emptyMessage = t('batches.empty.none');
  if (workflowId) emptyMessage = t('batches.empty.filtered');
  else if (filter !== 'all') emptyMessage = t('batches.empty.status');

  let emptyAction: { label: string; to: string } | undefined;
  if (workflowId) emptyAction = { label: t('batches.empty.clearFilter'), to: '/runs/batches' };
  else if (filter === 'all') emptyAction = { label: t('batches.empty.browse'), to: '/workflows' };

  return (
    <div className="batch-page">
      <PageHeading title={t('batches.page.title')} lede={t('batches.page.lede')} />
      <div className="batch-page__filters">
        <div className="batch-field">
          <label htmlFor={filterId}>{t('batches.page.statusFilter')}</label>
          <select
            id={filterId}
            className="batch-select"
            value={filter}
            onChange={(event) => change(event.target.value as Filter)}
          >
            {FILTERS.map((value) => (
              <option key={value} value={value}>
                {value === 'all' ? t('batches.page.statusAll') : t(`batches.status.${value}`)}
              </option>
            ))}
          </select>
        </div>
      </div>
      <section aria-label={t('batches.page.listLabel')} aria-busy={list.isFetching}>
        {list.isPending && (
          <BusyRegion label={t('batches.page.loading')}>
            <Skeleton shape="row" count={4} />
          </BusyRegion>
        )}
        {list.isError && !data && (
          <StatusBlock
            kind="error"
            message={t('batches.errors.failed')}
            action={{ label: t('batches.page.retry'), onClick: () => void list.refetch() }}
          />
        )}
        {data && data.items.length === 0 && (
          <StatusBlock kind="empty" message={emptyMessage} action={emptyAction} />
        )}
        {data && data.items.length > 0 && (
          <div className="batch-page__scroll">
            <ul className="batch-page__list">
              {data.items.map((item) => (
                <BatchRow key={item.id} item={item} />
              ))}
            </ul>
          </div>
        )}
      </section>
      {data && pages > 1 && (
        <nav className="batch-pager" aria-label={t('batches.page.pager')}>
          <button
            type="button"
            className="batch-btn batch-btn--quiet"
            disabled={page === 0}
            onClick={() => setPage((value) => Math.max(0, value - 1))}
          >
            {t('batches.page.previous')}
          </button>
          <span aria-live="polite">{t('batches.page.pageOf', { page: page + 1, pages })}</span>
          <button
            type="button"
            className="batch-btn batch-btn--quiet"
            disabled={page + 1 >= pages}
            onClick={() => setPage((value) => value + 1)}
          >
            {t('batches.page.next')}
          </button>
        </nav>
      )}
    </div>
  );
}
