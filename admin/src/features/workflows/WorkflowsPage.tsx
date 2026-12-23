import { getExportAdminWorkflowsUrl, ListAdminWorkflowsStatus } from '@flow-cortex/api-client';
import { Clock } from '@phosphor-icons/react';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { AdminList, Timestamp } from '../../app/AdminList';
import { ExportCsvButton } from '../../app/ExportCsvButton';
import { ListSearchToolbar } from '../../app/ListSearchToolbar';
import { useListFilters } from '../../app/useListFilters';
import { PageHeading } from '../../app/PageHeading';
import { can } from '../../app/permissions';
import { StatusPill } from '../../app/StatusPill';
import { usePageTitle } from '../../app/usePageTitle';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { useMeQuery } from '../auth/useAuth';
import { ImportWorkflowDialog } from './ImportWorkflowDialog';
import { workflowStatusLabel } from './workflowStatus';
import { useAdminWorkflows } from './useAdminWorkflows';

const STATUSES = Object.values(ListAdminWorkflowsStatus);

export function WorkflowsPage() {
  const { t } = useTranslation();
  usePageTitle(t('workflows.title'));
  const locale = activeLocale();
  const filters = useListFilters<ListAdminWorkflowsStatus>();
  const { status, q } = filters;
  const query = useAdminWorkflows(filters.page, status || undefined, q);
  const [importing, setImporting] = useState(false);
  const me = useMeQuery().data;
  const canExport = can(me, 'workflow.workflow.export');
  const exportUrl = getExportAdminWorkflowsUrl({
    ...(status ? { status } : {}),
    ...(q ? { q } : {}),
  });
  const columns = {
    name: t('workflows.columns.name'),
    owner: t('workflows.columns.owner'),
    status: t('workflows.columns.status'),
    shared: t('workflows.columns.shared'),
    steps: t('workflows.columns.steps'),
    runs: t('workflows.columns.runs'),
    runs7d: t('workflows.columns.runs7d'),
    lastRun: t('workflows.columns.lastRun'),
    updated: t('workflows.columns.updated'),
  };

  return (
    <div className="cortex-admin-ops">
      <PageHeading
        eyebrow={t('workflows.eyebrow')}
        title={t('workflows.title')}
        description={t('workflows.description')}
        actions={
          <>
            {can(me, 'workflow.workflow.manage') && (
              <button type="button" className="cortex-admin-btn" onClick={() => setImporting(true)}>
                {t('workflows.transfer.import')}
              </button>
            )}
            {canExport && <ExportCsvButton url={exportUrl} nounKey="workflows.noun" />}
          </>
        }
      />
      {importing && <ImportWorkflowDialog onClose={() => setImporting(false)} />}
      <AdminList
        query={query}
        nounKey="workflows.noun"
        tableLabelKey="workflows.tableLabel"
        statuses={STATUSES}
        statusLabel={(code) => workflowStatusLabel(t, code)}
        status={status}
        filtered={q !== ''}
        onStatusChange={filters.changeStatus}
        onPageChange={filters.setPage}
        toolbar={{
          label: t('workflows.tableLabel'),
          lead: <ListSearchToolbar filters={filters} keyPrefix="workflows" compact />,
        }}
      >
        {(workflows) => (
          <table className="cortex-admin-table">
            <thead>
              <tr>
                <th scope="col">{columns.name}</th>
                <th scope="col">{columns.owner}</th>
                <th scope="col">{columns.status}</th>
                <th scope="col">{columns.shared}</th>
                <th scope="col">{columns.steps}</th>
                <th scope="col">{columns.runs}</th>
                <th scope="col">{columns.runs7d}</th>
              </tr>
            </thead>
            <tbody>
              {workflows.map((workflow) => (
                <tr key={workflow.id}>
                  <td data-label={columns.name}>
                    <Link className="cortex-admin-link" to={`/workflows/${workflow.id}`}>
                      {workflow.name}
                    </Link>
                    <details className="cortex-admin-ops__details cortex-admin-ops__details--icon">
                      <summary aria-label={t('workflows.metadata')} title={t('workflows.metadata')}>
                        <Clock size={14} aria-hidden="true" />
                      </summary>
                      <dl>
                        <dt>{columns.lastRun}</dt>
                        <dd>
                          <Timestamp value={workflow.lastRunAt} />
                        </dd>
                        <dt>{columns.updated}</dt>
                        <dd>
                          <Timestamp value={workflow.updatedAt} />
                        </dd>
                      </dl>
                    </details>
                  </td>
                  <td data-label={columns.owner}>
                    {workflow.ownerEmail ?? t('workflows.deletedUser')}
                  </td>
                  <td data-label={columns.status}>
                    <StatusPill
                      tone={
                        workflow.status === ListAdminWorkflowsStatus.published ? 'success' : 'muted'
                      }
                      label={workflowStatusLabel(t, workflow.status)}
                    />
                  </td>
                  <td data-label={columns.shared} className="cortex-admin-ops__shared">
                    <StatusPill
                      tone={workflow.shared ? 'info' : 'muted'}
                      label={workflow.shared ? t('workflows.shared.yes') : t('workflows.shared.no')}
                    />
                  </td>
                  <td data-label={columns.steps}>{formatNumber(workflow.steps, locale)}</td>
                  <td data-label={columns.runs}>{formatNumber(workflow.runs, locale)}</td>
                  <td data-label={columns.runs7d}>
                    {formatNumber(workflow.runsLast7Days, locale)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </AdminList>
    </div>
  );
}
