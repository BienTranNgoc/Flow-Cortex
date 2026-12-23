import { ApiError, type CommunityReportRow } from '@flow-cortex/api-client';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Pager, Timestamp } from '../../app/AdminList';
import { EmptyState } from '../../app/EmptyState';
import { PageHeading } from '../../app/PageHeading';
import { StatusPill } from '../../app/StatusPill';
import { TableRegion } from '../../app/TableRegion';
import { usePageTitle } from '../../app/usePageTitle';
import { useMeQuery } from '../auth/useAuth';
import { ConfirmDialog } from '../content/EditorDialogs';
import {
  moderationStatusLabel,
  moderationStatusTone,
  reasonLabel,
} from '../workflowReports/reportStatus';
import {
  REPORT_FILTERS,
  rowActions,
  useCommunityReports,
  useReportAction,
  type ReportAction,
  type ReportFilter,
} from './useCommunityReports';
import './communityReports.css';

/** Reported posts and replies, one row each, with what staff can do about them. */
export function CommunityReportsPage() {
  const { t } = useTranslation();
  usePageTitle(t('communityReports.title'));
  const me = useMeQuery().data;
  const filterId = useId();
  const [status, setStatus] = useState<ReportFilter>('open');
  const [page, setPage] = useState(0);
  const [hiding, setHiding] = useState<CommunityReportRow | null>(null);
  const [done, setDone] = useState<ReportAction | null>(null);
  const doneRef = useRef<HTMLParagraphElement>(null);
  const query = useCommunityReports(status, page);
  const act = useReportAction();
  const data = query.data;

  // The row leaves the list with the button that was pressed, so the focus moves to what happened.
  useEffect(() => {
    if (done) doneRef.current?.focus();
  }, [done]);

  const failure = act.error
    ? ((act.error instanceof ApiError ? act.error.problem?.detail : undefined) ??
      t('communityReports.actionFailed'))
    : undefined;

  const run = (row: CommunityReportRow, action: ReportAction) => {
    if (act.isPending) return;
    setDone(null);
    act.mutate(
      { row, action },
      {
        onSuccess: () => {
          setHiding(null);
          setDone(action);
        },
      },
    );
  };

  const choose = (row: CommunityReportRow, action: ReportAction) => {
    if (action !== 'hide') {
      run(row, action);
      return;
    }
    if (act.isPending) return;
    act.reset();
    setDone(null);
    setHiding(row);
  };

  return (
    <div className="cortex-admin-ops">
      <PageHeading
        eyebrow={t('communityReports.eyebrow')}
        title={t('communityReports.title')}
        description={t('communityReports.description')}
      />
      <div className="cortex-admin-toolbar">
        <div className="cortex-admin-field">
          <label htmlFor={filterId}>{t('communityReports.filter.label')}</label>
          <select
            id={filterId}
            value={status}
            onChange={(event) => {
              setStatus(event.target.value as ReportFilter);
              setPage(0);
            }}
          >
            {REPORT_FILTERS.map((value) => (
              <option key={value} value={value}>
                {t(`communityReports.filter.${value}`)}
              </option>
            ))}
          </select>
        </div>
        <button type="button" className="cortex-admin-btn" onClick={() => void query.refetch()}>
          {t('communityReports.refresh')}
        </button>
      </div>

      <p ref={doneRef} role="status" tabIndex={-1} className="community-reports__done">
        {done && t(`communityReports.done.${done}`)}
      </p>
      {failure && !hiding && (
        <p className="cortex-admin-form-error" role="alert">
          {failure}
        </p>
      )}
      {query.isPending && (
        <output className="cortex-admin-loading">{t('communityReports.loading')}</output>
      )}
      {query.isError && (
        <div className="cortex-admin-error">
          <p role="alert">{t('communityReports.loadFailed')}</p>
          <button type="button" className="cortex-admin-btn" onClick={() => void query.refetch()}>
            {t('communityReports.retry')}
          </button>
        </div>
      )}
      {data?.items.length === 0 && data.page === 0 && (
        <EmptyState
          title={t(`communityReports.empty.${status}`)}
          description={t('communityReports.empty.hint')}
        />
      )}
      {data?.items.length === 0 && data.page > 0 && (
        <div className="cortex-admin-empty">
          <p>
            {t('common.shell.list.emptyPage', { noun: t('communityReports.noun', { count: 0 }) })}
          </p>
          <button type="button" className="cortex-admin-btn" onClick={() => setPage(0)}>
            {t('common.shell.list.backToFirstPage')}
          </button>
        </div>
      )}
      {data && data.items.length > 0 && (
        <TableRegion label={t('communityReports.tableLabel')} busy={query.isPlaceholderData}>
          <table className="cortex-admin-table">
            <thead>
              <tr>
                <th scope="col">{t('communityReports.columns.content')}</th>
                <th scope="col">{t('communityReports.columns.reports')}</th>
                <th scope="col">{t('communityReports.columns.state')}</th>
                <th scope="col">{t('communityReports.columns.reported')}</th>
                <th scope="col">{t('communityReports.columns.actions')}</th>
              </tr>
            </thead>
            <tbody>
              {data.items.map((row) => (
                <ReportRow
                  key={row.id}
                  row={row}
                  actions={rowActions(row, me)}
                  pending={act.isPending}
                  onAction={(action) => choose(row, action)}
                />
              ))}
            </tbody>
          </table>
        </TableRegion>
      )}
      {data && (data.items.length > 0 || data.page > 0) && (
        <Pager
          page={data.page}
          size={data.size}
          total={data.total}
          nounKey="communityReports.noun"
          onPageChange={setPage}
        />
      )}
      {hiding && (
        <ConfirmDialog
          title={t(`communityReports.confirm.${hiding.kind}`)}
          message={t('communityReports.confirm.message')}
          confirmLabel={t('communityReports.actions.hide')}
          pending={act.isPending}
          error={failure}
          onConfirm={() => run(hiding, 'hide')}
          onClose={() => {
            // A running hide still reports its outcome on the page.
            if (!act.isPending) act.reset();
            setHiding(null);
          }}
        />
      )}
    </div>
  );
}

interface ReportRowProps {
  readonly row: CommunityReportRow;
  readonly actions: readonly ReportAction[];
  readonly pending: boolean;
  readonly onAction: (action: ReportAction) => void;
}

function ReportRow({ row, actions, pending, onAction }: ReportRowProps) {
  const { t } = useTranslation();
  const state = row.hidden ? 'hidden' : 'visible';
  const what = t(`communityReports.by.${row.kind}`, { name: row.authorName });

  return (
    <tr>
      <td data-label={t('communityReports.columns.content')}>
        <strong>{t(`communityReports.kind.${row.kind}`)}</strong>
        <div>
          {row.authorName} (@{row.authorUsername})
        </div>
        <p className="community-reports__text">{row.body}</p>
        {row.images.length > 0 && (
          <ul className="community-reports__images">
            {row.images.map((image, index) => (
              <li key={image.id}>
                <a href={image.url} target="_blank" rel="noopener noreferrer">
                  <img
                    src={image.url}
                    width={image.width}
                    height={image.height}
                    loading="lazy"
                    alt={t('communityReports.imageAlt', { n: index + 1, name: row.authorName })}
                  />
                </a>
              </li>
            ))}
          </ul>
        )}
      </td>
      <td data-label={t('communityReports.columns.reports')}>
        <div>{t('communityReports.openReports', { n: row.openReports })}</div>
        <ul className="community-reports__list">
          {row.reasons.map(({ reason, count }) => (
            <li key={reason}>
              {t('communityReports.reasonCount', { reason: reasonLabel(t, reason), n: count })}
            </li>
          ))}
        </ul>
        {row.notes.length > 0 && (
          <>
            <strong>{t('communityReports.notes')}</strong>
            <ul className="community-reports__list">
              {row.notes.map((note, index) => (
                // Two members can write the same note, and a note carries no id.
                <li key={index} className="community-reports__text">
                  {note}
                </li>
              ))}
            </ul>
          </>
        )}
      </td>
      <td data-label={t('communityReports.columns.state')}>
        <StatusPill
          tone={moderationStatusTone(state)}
          label={moderationStatusLabel(t, state, false)}
        />
      </td>
      <td data-label={t('communityReports.columns.reported')}>
        <Timestamp value={row.lastReportedAt} />
      </td>
      <td data-label={t('communityReports.columns.actions')}>
        {actions.length === 0 && '—'}
        <div className="community-reports__actions">
          {actions.map((action) => (
            <button
              key={action}
              type="button"
              className={`cortex-admin-btn cortex-admin-btn--sm${action === 'hide' ? ' cortex-admin-btn--danger' : ''}`}
              aria-label={t('communityReports.actionNamed', {
                action: t(`communityReports.actions.${action}`),
                what,
              })}
              aria-disabled={pending}
              onClick={() => onAction(action)}
            >
              {t(`communityReports.actions.${action}`)}
            </button>
          ))}
        </div>
      </td>
    </tr>
  );
}
