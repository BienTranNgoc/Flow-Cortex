import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { BusyRegion } from '../../../app/BusyRegion';
import { Skeleton } from '../../../app/Skeleton';
import { StatusBlock } from '../../../app/StatusBlock';
import { activeLocale } from '../../../lib/i18n';
import { ENTITY_RUNS_PAGE_SIZE, formatWhen } from '../entitiesApi';
import { useEntityRuns } from '../hooks/useEntityQueries';
import { EntityPagination } from './EntityPagination';

interface EntityRunsTabProps {
  readonly entityId: string;
}

export function EntityRunsTab({ entityId }: Readonly<EntityRunsTabProps>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const [page, setPage] = useState(0);
  const runsQuery = useEntityRuns(entityId, page);

  if (runsQuery.isPending) {
    return (
      <BusyRegion label={t('entities.detail.runs.loading')}>
        <Skeleton shape="row" count={4} />
      </BusyRegion>
    );
  }

  if (runsQuery.isError && !runsQuery.data) {
    return (
      <StatusBlock
        kind="error"
        message={t('entities.detail.runs.failed')}
        action={{
          label: t('entities.detail.runs.retry'),
          onClick: () => void runsQuery.refetch(),
        }}
      />
    );
  }

  const runs = runsQuery.data?.items ?? [];
  const total = runsQuery.data?.total ?? 0;

  if (runs.length === 0) {
    return <StatusBlock kind="empty" message={t('entities.detail.runs.empty')} />;
  }

  return (
    <div className="entities-page">
      <div className="entities-table-wrap">
        <table className="entities-table" aria-label={t('entities.detail.runs.tableLabel')}>
          <thead>
            <tr>
              <th scope="col">{t('entities.detail.runs.workflowColumn')}</th>
              <th scope="col">{t('entities.detail.runs.versionColumn')}</th>
              <th scope="col">{t('entities.detail.runs.completedAt')}</th>
              <th scope="col">{t('entities.detail.runs.actionsColumn')}</th>
            </tr>
          </thead>
          <tbody>
            {runs.map((run) => {
              const target = run.workflowId
                ? `/workflows/${run.workflowId}/runs/${run.runId}`
                : `/runs/${run.runId}`;
              return (
                <tr key={run.runId}>
                  <td>{run.workflowName || t('entities.detail.runs.workflowUntitled')}</td>
                  <td className="entities-num">
                    {t('entities.detail.runs.versionUsed', { version: run.version })}
                  </td>
                  <td className="entities-num">
                    <time dateTime={run.completedAt}>{formatWhen(run.completedAt, locale)}</time>
                  </td>
                  <td>
                    <Link to={target} className="action-link">
                      {t('entities.detail.runs.openRun')}
                    </Link>
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>

      <EntityPagination
        page={page}
        pageSize={ENTITY_RUNS_PAGE_SIZE}
        total={total}
        onPageChange={setPage}
      />
    </div>
  );
}
