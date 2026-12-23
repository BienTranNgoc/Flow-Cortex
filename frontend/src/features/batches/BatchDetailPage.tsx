import {
  ApiError,
  ListBatchRowsStatus,
  type BatchResponse,
  type BatchRowResponse,
} from '@flow-cortex/api-client';
import { useQueryClient, type MutateOptions } from '@tanstack/react-query';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { formatDateTime } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { CancelBatchDialog } from './CancelBatchDialog';
import { BatchStatusPill } from './BatchStatusPill';
import { batchProblem, type BatchProblem, type BatchRoute } from './errorMap';
import {
  BATCH_ROWS_PAGE_SIZE,
  batchKeys,
  findChildBatchId,
  finishedRows,
  isUnfinished,
  useBatchQuery,
  useBatchRows,
  useCancelBatch,
  useChildBatchId,
  usePauseBatch,
  useResumeBatch,
  useRetryBatch,
} from './useBatches';
import './batches.css';

type RowFilter = 'all' | ListBatchRowsStatus;

const ROW_FILTERS: readonly RowFilter[] = ['all', ...Object.values(ListBatchRowsStatus)];
const COUNT_KEYS = ['pendingRows', 'runningRows', 'completedRows', 'failedRows', 'cancelledRows'] as const;
const COUNT_LABELS = ['pending', 'running', 'completed', 'failed', 'cancelled'] as const;

function whenText(value: string): string {
  return formatDateTime(value, activeLocale(), { dateStyle: 'medium', timeStyle: 'short' });
}

function Rows({
  batch,
  polling,
}: Readonly<{ batch: BatchResponse; polling: boolean }>) {
  const { t } = useTranslation();
  const filterId = useId();
  const [filter, setFilter] = useState<RowFilter>('all');
  const [page, setPage] = useState(0);
  const rows = useBatchRows(batch.id, filter === 'all' ? undefined : filter, page, polling);
  const data = rows.data;
  const pages = data ? Math.max(1, Math.ceil(data.total / BATCH_ROWS_PAGE_SIZE)) : 1;

  return (
    <section aria-label={t('batches.rows.title')} className="batch-rows">
      <h2>{t('batches.rows.title')}</h2>
      <div className="batch-field">
        <label htmlFor={filterId}>{t('batches.rows.filter')}</label>
        <select
          id={filterId}
          className="batch-select"
          value={filter}
          onChange={(event) => {
            setFilter(event.target.value as RowFilter);
            setPage(0);
          }}
        >
          {ROW_FILTERS.map((value) => (
            <option key={value} value={value}>
              {value === 'all' ? t('batches.rows.all') : t(`batches.rowStatus.${value}`)}
            </option>
          ))}
        </select>
      </div>
      {rows.isPending && (
        <BusyRegion label={t('batches.rows.loading')}>
          <Skeleton shape="row" count={3} />
        </BusyRegion>
      )}
      {rows.isError && !data && (
        <StatusBlock
          kind="error"
          message={t('batches.errors.failed')}
          action={{ label: t('batches.rows.retry'), onClick: () => void rows.refetch() }}
        />
      )}
      {data && data.items.length === 0 && (
        <StatusBlock kind="empty" message={t('batches.rows.empty')} />
      )}
      {data && data.items.length > 0 && (
        <div
          className="batch-rows__scroll"
          tabIndex={0}
          role="region"
          aria-label={t('batches.rows.tableLabel')}
        >
          <table className="batch-rows__table">
            <thead>
              <tr>
                <th scope="col">{t('batches.rows.index')}</th>
                <th scope="col">{t('batches.rows.input')}</th>
                <th scope="col">{t('batches.rows.status')}</th>
                <th scope="col">{t('batches.rows.error')}</th>
                <th scope="col">{t('batches.rows.run')}</th>
              </tr>
            </thead>
            <tbody>
              {data.items.map((row: BatchRowResponse) => (
                <tr key={row.rowIndex}>
                  <td>{row.rowIndex + 1}</td>
                  <td className="batch-rows__input">{row.input}</td>
                  <td>
                    <BatchStatusPill status={row.status} kind="row" />
                  </td>
                  <td className="batch-rows__error">{row.errorMessage ?? ''}</td>
                  <td>
                    {row.runId && (
                      <Link
                        className="batch-link"
                        to={`/workflows/${batch.workflowId}/runs/${row.runId}`}
                      >
                        {t('batches.rows.openRun')}
                      </Link>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {data && pages > 1 && (
        <nav className="batch-pager" aria-label={t('batches.rows.pager')}>
          <button
            type="button"
            className="batch-btn batch-btn--quiet"
            disabled={page === 0}
            onClick={() => setPage((value) => Math.max(0, value - 1))}
          >
            {t('batches.rows.previous')}
          </button>
          <span aria-live="polite">{t('batches.rows.pageOf', { page: page + 1, pages })}</span>
          <button
            type="button"
            className="batch-btn batch-btn--quiet"
            disabled={page + 1 >= pages}
            onClick={() => setPage((value) => value + 1)}
          >
            {t('batches.rows.next')}
          </button>
        </nav>
      )}
    </section>
  );
}

/**
 * `/runs/batches/:batchId`: the status, the five counts as a progress bar with text, the pause or
 * cancel reason in words, the actions that fit the status, and the rows table. While the batch is
 * running or paused it and the shown rows page are read again every 5 s (design D-12); changes are
 * announced in a polite live region.
 */
export function BatchDetailPage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const client = useQueryClient();
  const batchId = useParams().batchId ?? '';
  const query = useBatchQuery(batchId);
  const batch = query.data;
  const unfinished = isUnfinished(batch?.status);
  const child = useChildBatchId(batch);
  const pause = usePauseBatch(batchId);
  const resume = useResumeBatch(batchId);
  const cancel = useCancelBatch(batchId);
  const retry = useRetryBatch(batchId);
  const [notice, setNotice] = useState<BatchProblem | null>(null);
  const [confirming, setConfirming] = useState(false);
  const [retryRemoved, setRetryRemoved] = useState(false);
  const [alreadyRetriedId, setAlreadyRetriedId] = useState<string | null>(null);
  const [gone, setGone] = useState(false);
  const [announcement, setAnnouncement] = useState('');
  const previous = useRef<{ completed: number; status: string } | null>(null);

  const completed = batch?.completedRows;
  const status = batch?.status;
  const total = batch?.totalRows;
  useEffect(() => {
    if (completed === undefined || status === undefined || total === undefined) return;
    const before = previous.current;
    previous.current = { completed, status };
    if (!before) return;
    if (before.completed !== completed) {
      setAnnouncement(t('batches.detail.announce', { completed, total }));
    } else if (before.status !== status) {
      setAnnouncement(t('batches.detail.announceStatus', { status: t(`batches.status.${status}`) }));
    }
    // Rows that were running when the status changed are read once more, so the table ends in the final state.
    if (before.status !== status) {
      void client.invalidateQueries({ queryKey: [...batchKeys.one(batchId), 'rows'] });
    }
  }, [completed, status, total, t, client, batchId]);

  async function onRefused(error: unknown, route: BatchRoute) {
    let ctx = {};
    if (route === 'retry' && error instanceof ApiError && error.status === 409 && batch) {
      const childId = await findChildBatchId(batch.workflowId, batch.id).catch(() => undefined);
      ctx = { finished: Boolean(batch.finishedAt), childFound: childId !== undefined };
      if (childId) setAlreadyRetriedId(childId);
    } else if (error instanceof ApiError && error.status === 409) {
      const fresh = (await query.refetch()).data;
      ctx = { status: fresh ? t(`batches.status.${fresh.status}`) : '' };
    }
    const problem = batchProblem(error, route, t, ctx);
    setNotice(problem);
    switch (problem.effect) {
      case 'refetch':
        void query.refetch();
        break;
      case 'removeRetry':
        setRetryRemoved(true);
        break;
      case 'batchGone':
        setGone(true);
        break;
      default:
        break;
    }
  }

  function act<V = void>(
    route: BatchRoute,
    start: (options: MutateOptions<BatchResponse, Error, V>) => void,
    onSuccess?: (batch: BatchResponse) => void,
  ) {
    setNotice(null);
    start({
      ...(onSuccess ? { onSuccess } : {}),
      onError: (error) => void onRefused(error, route),
    });
  }

  /** A retry opens the batch it created. */
  function startRetry(acknowledgeRepeat: boolean) {
    act<boolean>('retry', (options) => retry.mutate(acknowledgeRepeat, options), (created) =>
      navigate(`/runs/batches/${created.id}`),
    );
  }

  if (gone || (query.isError && !batch)) {
    const refused = query.isError ? batchProblem(query.error, 'get', t) : null;
    const missing = gone || refused?.effect === 'batchGone';
    return (
      <div className="batch-detail">
        <StatusBlock
          kind="error"
          message={missing ? t('batches.errors.batchGone') : t('batches.errors.failed')}
          action={
            missing
              ? { label: t('batches.errors.openList'), to: '/runs/batches' }
              : { label: t('batches.detail.retry'), onClick: () => void query.refetch() }
          }
        />
      </div>
    );
  }

  if (!batch) {
    return (
      <div className="batch-detail">
        <BusyRegion label={t('batches.detail.loading')}>
          <Skeleton shape="row" count={3} />
        </BusyRegion>
      </div>
    );
  }

  const finished = finishedRows(batch);
  const percent = batch.totalRows === 0 ? 0 : Math.round((finished / batch.totalRows) * 100);
  const childId = alreadyRetriedId ?? child.data ?? null;
  const canRetry =
    !unfinished &&
    batch.failedRows > 0 &&
    !retryRemoved &&
    !child.isPending &&
    (child.data == null || alreadyRetriedId !== null);
  const busy = pause.isPending || resume.isPending || cancel.isPending || retry.isPending;
  const name = batch.name?.trim() || t('batches.list.unnamed');

  return (
    <div className="batch-detail">
      <PageHeading
        breadcrumbs={[
          { label: t('common.nav.runs'), to: '/runs' },
          { label: t('batches.detail.back'), to: '/runs/batches' },
          { label: name },
        ]}
        title={name}
      />
      <div className="batch-detail__head">
        <BatchStatusPill status={batch.status} />
        <Link className="batch-link" to={`/workflows/${batch.workflowId}`}>
          {batch.workflowName}
        </Link>
        <p className="batch-detail__meta">{t('batches.detail.created', { when: whenText(batch.createdAt) })}</p>
        <p className="batch-detail__meta">
          {t('batches.detail.concurrency', { count: batch.concurrency })}
        </p>
      </div>

      <section className="batch-detail__progress">
        <div
          className="batch-progress"
          role="progressbar"
          aria-label={t('batches.detail.progressLabel')}
          aria-valuemin={0}
          aria-valuemax={batch.totalRows}
          aria-valuenow={finished}
          aria-valuetext={t('batches.detail.progressText', { finished, total: batch.totalRows })}
        >
          <div className="batch-progress__fill" style={{ width: `${percent}%` }} />
        </div>
        <p>{t('batches.detail.progressText', { finished, total: batch.totalRows })}</p>
        <ul className="batch-counts">
          {COUNT_KEYS.map((key, index) => (
            <li key={key}>{t(`batches.detail.counts.${COUNT_LABELS[index]}`, { count: batch[key] })}</li>
          ))}
        </ul>
        <p className="visually-hidden" aria-live="polite" role="status">
          {announcement}
        </p>
      </section>

      {batch.status === 'paused' && batch.pauseReason && (
        <p className="batch-reason">
          {t(`batches.pause.${batch.pauseReason}`)}
          {batch.pauseReason === 'insufficientCredits' && (
            <Link className="batch-link" to="/profile">
              {t('batches.pause.topUp')}
            </Link>
          )}
        </p>
      )}
      {batch.status === 'cancelled' && batch.cancelReason && (
        <p className="batch-reason">{t(`batches.cancel.${batch.cancelReason}`)}</p>
      )}

      <div className="batch-actions" role="group" aria-label={t('batches.actions.label')}>
        {batch.status === 'running' && (
          <button
            type="button"
            className="batch-btn"
            aria-busy={pause.isPending}
            disabled={busy}
            onClick={() => act('pause', (options) => pause.mutate(undefined, options))}
          >
            {t('batches.actions.pause')}
          </button>
        )}
        {batch.status === 'paused' && (
          <button
            type="button"
            className="batch-btn"
            aria-busy={resume.isPending}
            disabled={busy}
            onClick={() => act('resume', (options) => resume.mutate(undefined, options))}
          >
            {t('batches.actions.resume')}
          </button>
        )}
        {unfinished && (
          <button
            type="button"
            className="batch-btn"
            aria-busy={cancel.isPending}
            disabled={busy}
            onClick={() => {
              setNotice(null);
              setConfirming(true);
            }}
          >
            {t('batches.actions.cancel')}
          </button>
        )}
        {canRetry && (
          <button
            type="button"
            className="batch-btn batch-btn--primary"
            aria-busy={retry.isPending}
            disabled={busy || alreadyRetriedId !== null}
            onClick={() => startRetry(false)}
          >
            {t('batches.actions.retryFailed')}
          </button>
        )}
        {childId && (
          <Link className="batch-link" to={`/runs/batches/${childId}`}>
            {t('batches.errors.openRetry')}
          </Link>
        )}
      </div>

      {notice && (
        <div role="alert" className="batch-alert">
          <p>{notice.message}</p>
          {notice.detail && <p>{notice.detail}</p>}
          {notice.credits && (
            <Link className="batch-link" to="/profile">
              {t('batches.errors.topUp')}
            </Link>
          )}
          {notice.linkToList && (
            <Link className="batch-link" to="/runs/batches">
              {t('batches.errors.unfinishedLink')}
            </Link>
          )}
          {notice.effect === 'retry' && (
            <button
              type="button"
              className="batch-btn"
              onClick={() => startRetry(retry.variables ?? false)}
            >
              {t('batches.errors.retry')}
            </button>
          )}
          {notice.effect === 'confirmRepeat' && (
            <button type="button" className="batch-btn" onClick={() => startRetry(true)}>
              {t('batches.errors.sendAgain')}
            </button>
          )}
        </div>
      )}

      <Rows batch={batch} polling={unfinished} />

      <CancelBatchDialog
        open={confirming}
        cancelling={cancel.isPending}
        onKeep={() => setConfirming(false)}
        onCancel={() => {
          act('cancel', (options) =>
            cancel.mutate(undefined, { ...options, onSettled: () => setConfirming(false) }),
          );
        }}
      />
    </div>
  );
}
