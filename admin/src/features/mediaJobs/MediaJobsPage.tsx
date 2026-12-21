import { ListAdminMediaJobsStatus } from '@flow-cortex/api-client';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { AdminList, Timestamp } from '../../app/AdminList';
import { PageHeading } from '../../app/PageHeading';
import { StatusPill, type StatusTone } from '../../app/StatusPill';
import { effectiveJobDeadline, jobDetail } from './jobDetail';
import { jobStatusLabel } from './jobStatus';
import { usePageTitle } from '../../app/usePageTitle';
import { useMediaJobs } from './useMediaJobs';

const STATUSES = Object.values(ListAdminMediaJobsStatus);

function mediaJobTone(status: string): StatusTone {
  switch (status) {
    case 'completed':
      return 'success';
    case 'error':
      return 'error';
    case 'running':
      return 'info';
    default:
      return 'muted';
  }
}

export function MediaJobsPage() {
  const { t } = useTranslation();
  usePageTitle(t('mediaJobs.title'));
  const [page, setPage] = useState(0);
  const [status, setStatus] = useState<ListAdminMediaJobsStatus | ''>('');
  const query = useMediaJobs(page, status || undefined);
  const now = Date.now();
  const columns = {
    jobId: t('mediaJobs.columns.jobId'),
    run: t('mediaJobs.columns.run'),
    step: t('mediaJobs.columns.step'),
    capability: t('mediaJobs.columns.capability'),
    status: t('mediaJobs.columns.status'),
    detail: t('mediaJobs.columns.detail'),
    attempt: t('mediaJobs.columns.attempt'),
    deliveryCount: t('mediaJobs.columns.deliveryCount'),
    pickedUp: t('mediaJobs.columns.pickedUp'),
    queueDeadline: t('mediaJobs.columns.queueDeadline'),
    leaseUntil: t('mediaJobs.columns.leaseUntil'),
    runDeadline: t('mediaJobs.columns.runDeadline'),
    deadline: t('mediaJobs.columns.deadline'),
  };

  return (
    <div className="cortex-admin-ops">
      <PageHeading
        eyebrow={t('mediaJobs.eyebrow')}
        title={t('mediaJobs.title')}
        description={t('mediaJobs.description')}
        actions={
          <button type="button" className="cortex-admin-btn" onClick={() => void query.refetch()}>
            {t('common.shell.list.refresh')}
          </button>
        }
      />
      <AdminList
        query={query}
        nounKey="mediaJobs.noun"
        tableLabelKey="mediaJobs.tableLabel"
        statuses={STATUSES}
        statusLabel={(code) => jobStatusLabel(t, code)}
        status={status}
        onStatusChange={(next) => {
          setStatus(next as ListAdminMediaJobsStatus | '');
          setPage(0);
        }}
        onPageChange={setPage}
        refreshInToolbar={false}
        toolbar={{
          label: t('mediaJobs.tableLabel'),
          trailing: !query.isPlaceholderData && query.data && query.data.items.length > 0 && (
            <>
              <StatusPill
                tone="info"
                label={t('mediaJobs.runningOnPage', {
                  count: query.data.items.filter(({ status }) => status === 'running').length,
                })}
              />
              <StatusPill
                tone="error"
                label={t('mediaJobs.expiredOnPage', {
                  count: query.data.items.filter(
                    (job) =>
                      job.status === 'running' &&
                      job.pickedUpAt &&
                      job.leaseUntil &&
                      Date.parse(job.leaseUntil) < now,
                  ).length,
                })}
              />
            </>
          ),
        }}
      >
        {(jobs) => (
          <table className="cortex-admin-table">
            <thead>
              <tr>
                <th scope="col">{columns.jobId}</th>
                <th scope="col">{columns.run}</th>
                <th scope="col">{columns.step}</th>
                <th scope="col">{columns.capability}</th>
                <th scope="col">{columns.status}</th>
                <th scope="col">{columns.detail}</th>
                <th scope="col">{columns.attempt}</th>
                <th scope="col">{columns.deadline}</th>
              </tr>
            </thead>
            <tbody>
              {jobs.map((job) => {
                const detail = jobDetail(job, now);
                const detailText = 'labelKey' in detail ? t(detail.labelKey) : detail.text;
                return (
                  <tr key={job.jobId}>
                    <td data-label={columns.jobId}>
                      <code className="cortex-admin-table-job-id">{job.jobId}</code>
                    </td>
                    <td data-label={columns.run}>
                      <Link className="cortex-admin-link" to={`/runs/${job.runId}`}>
                        <code className="cortex-admin-table-job-id">{job.runId}</code>
                      </Link>
                    </td>
                    <td data-label={columns.step}>{job.stepOrder}</td>
                    <td data-label={columns.capability}>{job.capability}</td>
                    <td data-label={columns.status}>
                      <StatusPill
                        tone={mediaJobTone(job.status)}
                        label={jobStatusLabel(t, job.status)}
                        dot
                      />
                    </td>
                    <td data-label={columns.detail} data-testid="job-detail">
                      {detail.marker ? (
                        <strong className="cortex-admin-table-job-marker">{detailText}</strong>
                      ) : (
                        <span>{detailText}</span>
                      )}
                      {'message' in detail && detail.message && (
                        <span className="cortex-admin-table-job-message">{detail.message}</span>
                      )}
                    </td>
                    <td data-label={columns.attempt} data-testid="job-attempt">
                      {job.attempt ?? '—'}
                    </td>
                    <td data-label={columns.deadline}>
                      <details className="cortex-admin-ops__details">
                        <summary aria-label={t('mediaJobs.deadlineDetails')}>
                          <Timestamp value={effectiveJobDeadline(job).at} />
                        </summary>
                        <dl>
                          <dt>{columns.deliveryCount}</dt>
                          <dd data-testid="job-deliveries">{job.deliveryCount ?? '—'}</dd>
                          <dt>{columns.pickedUp}</dt>
                          <dd>
                            <Timestamp value={job.pickedUpAt} />
                          </dd>
                          <dt>{columns.queueDeadline}</dt>
                          <dd>
                            <Timestamp value={job.queueDeadline} />
                          </dd>
                          <dt>{columns.leaseUntil}</dt>
                          <dd>
                            <Timestamp value={job.leaseUntil} />
                          </dd>
                          <dt>{columns.runDeadline}</dt>
                          <dd>
                            <Timestamp value={job.runDeadline} />
                          </dd>
                        </dl>
                      </details>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        )}
      </AdminList>
    </div>
  );
}
