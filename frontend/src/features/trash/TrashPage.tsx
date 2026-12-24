import { ListTrashSort, type TrashItem } from '@flow-cortex/api-client';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../app/BusyRegion';
import { PageContainer } from '../../app/layout/PageContainer';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { formatDateTime, formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { problemDetailOf } from '../../lib/problemMessage';
import { ConfirmDialog } from '../drive/shared/ConfirmDialog';
import { Pagination } from '../drive/shared/Pagination';
import { TRASH_PAGE_SIZE, useTrashAction, useTrashList } from './useTrash';
import './trash.css';

/** `counts` holds one entry per type the server can restore, and this one for all of them. */
const ALL = 'all';
const SORTS = Object.values(ListTrashSort);

/** `/trash`: what the member deleted, with the days left; bring an item back or delete it for good. */
export function TrashPage() {
  const { t } = useTranslation();
  const [type, setType] = useState<string | null>(null);
  const [sort, setSort] = useState<ListTrashSort>('recent');
  const [page, setPage] = useState(0);
  const [doomed, setDoomed] = useState<TrashItem | null>(null);
  const [status, setStatus] = useState<string | null>(null);
  const [refusal, setRefusal] = useState<string | null>(null);
  const headingRef = useRef<HTMLHeadingElement>(null);
  const typeId = useId();
  const sortId = useId();
  const trash = useTrashList({ type, sort, page });
  const restore = useTrashAction('restore');
  const purge = useTrashAction('purge');
  const locale = activeLocale();
  const data = trash.data;
  const lastPage = data ? Math.max(0, Math.ceil(data.total / TRASH_PAGE_SIZE) - 1) : 0;

  // The last item of the last page left: show the page that is now the last one.
  useEffect(() => {
    if (data && page > lastPage) setPage(lastPage);
  }, [data, page, lastPage]);

  const typeLabel = (key: string) => t(`trash.type.${key}`, { defaultValue: key });

  /** The row that was acted on is gone, so focus goes to the page heading. */
  const done = (message: string) => {
    setStatus(message);
    headingRef.current?.focus();
  };

  const bringBack = (item: TrashItem) => {
    setStatus(null);
    setRefusal(null);
    restore.mutate(
      { type: item.type, id: item.id },
      {
        onSuccess: () =>
          done(
            t(item.type === 'workflow' ? 'trash.restoredWorkflow' : 'trash.restored', {
              name: item.name,
            }),
          ),
        onError: (error) => setRefusal(problemDetailOf(error) ?? t('trash.restoreFailed')),
      },
    );
  };

  return (
    <PageContainer variant="directory" className="trash-page">
      <PageHeading
        ref={headingRef}
        title={t('trash.title')}
        lede={`${t('trash.lede')} ${t('trash.uploadsNote')}`}
      />
      <div className="page-toolbar trash-toolbar">
        <label htmlFor={typeId}>{t('trash.filter')}</label>
        <select
          id={typeId}
          value={type ?? ALL}
          onChange={(event) => {
            setType(event.target.value === ALL ? null : event.target.value);
            setPage(0);
          }}
        >
          <option value={ALL}>{t('trash.type.all')}</option>
          {Object.entries(data?.counts ?? {})
            .filter(([key]) => key !== ALL)
            .map(([key, count]) => (
              <option key={key} value={key}>
                {t('trash.typeCount', { type: typeLabel(key), n: formatNumber(count, locale) })}
              </option>
            ))}
        </select>
        <label htmlFor={sortId}>{t('trash.sort')}</label>
        <select
          id={sortId}
          value={sort}
          onChange={(event) => {
            setSort(event.target.value as ListTrashSort);
            setPage(0);
          }}
        >
          {SORTS.map((value) => (
            <option key={value} value={value}>
              {t(`trash.sortBy.${value}`)}
            </option>
          ))}
        </select>
      </div>
      <output className="trash-status">{status}</output>
      {refusal && (
        <p role="alert" className="trash-refusal">
          {refusal}
        </p>
      )}
      {trash.isPending && (
        <BusyRegion label={t('trash.loading')}>
          <Skeleton shape="row" count={4} />
        </BusyRegion>
      )}
      {trash.isError && (
        <StatusBlock
          kind="error"
          message={problemDetailOf(trash.error) ?? t('trash.loadError')}
          action={{ label: t('common.state.retry'), onClick: () => void trash.refetch() }}
        />
      )}
      {data?.total === 0 && (
        <StatusBlock kind="empty" message={t(type === null ? 'trash.empty' : 'trash.noMatch')} />
      )}
      {data && data.items.length > 0 && (
        <ul className="trash-list" aria-label={t('trash.title')} aria-busy={trash.isFetching}>
          {data.items.map((item) => (
            <li key={`${item.type}:${item.id}`} className="page-card trash-item">
              <div className="trash-item__text">
                <strong className="trash-item__name">{item.name}</strong>
                <span className="trash-item__meta">
                  {typeLabel(item.type)}
                  {' · '}
                  {t(`trash.deletedBy.${item.deletedBy}`, {
                    time: formatDateTime(item.deletedAt, locale, { dateStyle: 'medium' }),
                    name: item.deletedByName,
                  })}
                </span>
                <span className="trash-item__days">
                  {t(item.remainingDays === 0 ? 'trash.daysNone' : 'trash.days', {
                    count: item.remainingDays,
                    n: formatNumber(item.remainingDays, locale),
                  })}
                </span>
              </div>
              <div className="trash-item__actions">
                <button
                  type="button"
                  disabled={restore.isPending}
                  aria-label={t('trash.restoreNamed', { name: item.name })}
                  onClick={() => bringBack(item)}
                >
                  {t('trash.restore')}
                </button>
                <button
                  type="button"
                  aria-label={t('trash.purgeNamed', { name: item.name })}
                  onClick={() => {
                    purge.reset();
                    setStatus(null);
                    setRefusal(null);
                    setDoomed(item);
                  }}
                >
                  {t('trash.purge')}
                </button>
              </div>
            </li>
          ))}
        </ul>
      )}
      {data && (
        <Pagination page={page} total={data.total} size={TRASH_PAGE_SIZE} onPage={setPage} />
      )}
      <ConfirmDialog
        open={doomed !== null}
        title={t('trash.confirmTitle')}
        message={t(doomed?.type === 'workflow' ? 'trash.confirmWorkflow' : 'trash.confirm', {
          name: doomed?.name ?? '',
        })}
        confirmLabel={t('trash.purge')}
        busyLabel={t('trash.purging')}
        error={
          purge.isError ? (problemDetailOf(purge.error) ?? t('trash.purgeFailed')) : null
        }
        busy={purge.isPending}
        onCancel={() => setDoomed(null)}
        onConfirm={() => {
          if (!doomed) return;
          purge.mutate(
            { type: doomed.type, id: doomed.id },
            {
              onSuccess: () => {
                setDoomed(null);
                done(t('trash.purged', { name: doomed.name }));
              },
            },
          );
        }}
      />
    </PageContainer>
  );
}
