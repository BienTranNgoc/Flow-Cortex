import {
  authHeaders,
  getAdminRunStatusSummary,
  listAdminMediaJobs,
  ListAdminMediaJobsStatus,
  ListAdminRunsStatus,
  listAdminWorkflows,
  listWorkflowReports,
  unwrap,
} from '@flow-cortex/api-client';
import { ArrowsClockwise } from '@phosphor-icons/react';
import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { z } from 'zod';
import { Timestamp } from '../../app/AdminList';
import { BarSeries } from '../../app/BarSeries';
import { EmptyState } from '../../app/EmptyState';
import { MetricCard } from '../../app/MetricCard';
import { PageHeading } from '../../app/PageHeading';
import { StatusPill } from '../../app/StatusPill';
import { can } from '../../app/permissions';
import { usePageTitle } from '../../app/usePageTitle';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { useMeQuery } from '../auth/useAuth';
import { useAdminRuns } from '../runs/useAdminRuns';
import { useOpenCount } from '../support/useOpenCount';
import { useSlaSummary } from '../support/requests/useAdminRequests';
import { useUserStatsQuery } from '../users/useUsers';
import { DashboardDonut } from './DashboardDonut';
import { useAdminDailyStats, type DailyWindow } from './useAdminDailyStats';
import './dashboard.css';

const DAILY_WINDOWS: readonly DailyWindow[] = [7, 14, 30];
const runCountSchema = z.number().int().nonnegative();
const runStatusSummarySchema = z
  .object({
    total: runCountSchema,
    completed: runCountSchema,
    failed: runCountSchema,
    running: runCountSchema,
    waitingApproval: runCountSchema,
    other: runCountSchema,
  })
  .refine(
    ({ total, completed, failed, running, waitingApproval, other }) =>
      total === completed + failed + running + waitingApproval + other,
  );
const RUN_STATUS_TONES = [
  { key: 'completed', tone: 'success' },
  { key: 'failed', tone: 'error' },
  { key: 'running', tone: 'info' },
  { key: 'waitingApproval', tone: 'warning' },
  { key: 'other', tone: 'muted' },
] as const;

function resolveOptionalCount(
  allowed: boolean,
  isError: boolean,
  value: number | undefined,
): number | undefined {
  if (!allowed) return 0;
  return isError ? undefined : value;
}

interface DashboardWindowSwitchProps {
  readonly days: DailyWindow;
  readonly onChange: (window: DailyWindow) => void;
  readonly isRefreshing: boolean;
  readonly onRefresh: () => void;
}

function DashboardHeaderActions({
  days,
  onChange,
  isRefreshing,
  onRefresh,
}: DashboardWindowSwitchProps) {
  const { t } = useTranslation();
  return (
    <>
      <fieldset className="dashboard-window-switch">
        <legend className="visually-hidden">{t('dashboard.dailyChart.windowLabel')}</legend>
        {DAILY_WINDOWS.map((win) => (
          <button
            key={win}
            type="button"
            className="dashboard-window-switch__btn"
            aria-pressed={days === win}
            onClick={() => onChange(win)}
          >
            {t(`dashboard.dailyChart.days${win}`)}
          </button>
        ))}
      </fieldset>
      <button
        type="button"
        className="cortex-admin-btn"
        onClick={onRefresh}
        disabled={isRefreshing}
      >
        <ArrowsClockwise size={16} aria-hidden="true" />
        <span>{isRefreshing ? t('dashboard.refreshing') : t('dashboard.refresh')}</span>
      </button>
    </>
  );
}

export function DashboardPage() {
  const { t } = useTranslation();
  const locale = activeLocale();
  usePageTitle(t('dashboard.title'));
  const me = useMeQuery().data;
  const canViewUsers = can(me, 'user.account.view');
  const canViewWorkflows = can(me, 'workflow.workflow.view');
  const canViewSupport = can(me, 'support.ticket.view');
  const canViewReports = can(me, 'moderation.report.view');

  const [days, setDays] = useState<DailyWindow>(14);

  const statsQuery = useUserStatsQuery(canViewUsers);
  const runStatusQuery = useQuery({
    queryKey: ['admin', 'runs', 'status-summary'],
    queryFn: async () =>
      runStatusSummarySchema.parse(await unwrap(getAdminRunStatusSummary(authHeaders()))),
  });
  const failedRuns = useAdminRuns(0, { status: ListAdminRunsStatus.error });
  const dailyStats = useAdminDailyStats(days);

  const topWorkflowsQuery = useQuery({
    queryKey: ['admin', 'dashboard', 'topWorkflows'],
    queryFn: () =>
      unwrap(listAdminWorkflows({ page: 0, size: 5, sort: 'runsLast7Days' }, authHeaders())),
    enabled: canViewWorkflows,
  });

  const mediaRunningQuery = useQuery({
    queryKey: ['admin', 'dashboard', 'mediaRunning'],
    queryFn: () =>
      unwrap(
        listAdminMediaJobs(
          { page: 0, size: 1, status: ListAdminMediaJobsStatus.running },
          authHeaders(),
        ),
      ),
  });

  const mediaPendingQuery = useQuery({
    queryKey: ['admin', 'dashboard', 'mediaPending'],
    queryFn: () =>
      unwrap(
        listAdminMediaJobs(
          { page: 0, size: 1, status: ListAdminMediaJobsStatus.pending },
          authHeaders(),
        ),
      ),
  });

  const supportOpenCount = useOpenCount(canViewSupport);
  const supportSla = useSlaSummary({ page: 0 }, canViewSupport);

  const pendingReportsQuery = useQuery({
    queryKey: ['admin', 'dashboard', 'pendingReports'],
    queryFn: () =>
      unwrap(listWorkflowReports({ page: 0, size: 1, status: 'pending' }, authHeaders())),
    enabled: canViewReports,
  });

  const stats = statsQuery.data;
  const runSummary = runStatusQuery.data;
  const refreshQueries = [
    ...(canViewUsers ? [statsQuery] : []),
    ...(canViewWorkflows ? [topWorkflowsQuery] : []),
    ...(canViewSupport ? [supportOpenCount, supportSla] : []),
    ...(canViewReports ? [pendingReportsQuery] : []),
    runStatusQuery,
    dailyStats,
    mediaRunningQuery,
    mediaPendingQuery,
    failedRuns,
  ];
  const failedItems = failedRuns.data?.items.slice(0, 5) ?? [];
  const isRefreshing = refreshQueries.some((query) => query.isFetching);

  const count = (value: number | undefined) =>
    value === undefined ? '—' : formatNumber(value, locale);

  const openRequests = resolveOptionalCount(
    canViewSupport,
    supportOpenCount.isError,
    supportOpenCount.data,
  );
  const pendingReports = resolveOptionalCount(
    canViewReports,
    pendingReportsQuery.isError,
    pendingReportsQuery.data?.total,
  );
  const needsAttentionTotal =
    openRequests === undefined || pendingReports === undefined
      ? undefined
      : openRequests + pendingReports;

  const topWorkflows = (topWorkflowsQuery.data?.items ?? []).filter(
    (workflow) => workflow.runsLast7Days > 0,
  );
  const maxWorkflowRuns = topWorkflows[0]?.runsLast7Days ?? 1;
  const percent = new Intl.NumberFormat(locale, { style: 'percent', maximumFractionDigits: 1 });
  const successRate =
    runSummary && runSummary.total > 0
      ? percent.format(runSummary.completed / runSummary.total)
      : undefined;
  const dailySummary = dailyStats.data?.reduce(
    (total, point) => ({
      runs: total.runs + point.runs,
      failed: total.failed + point.failed,
    }),
    { runs: 0, failed: 0 },
  );
  const shortDay = new Intl.DateTimeFormat(locale, {
    timeZone: 'UTC',
    day: '2-digit',
    month: '2-digit',
  });

  const refresh = () => {
    void Promise.all(refreshQueries.map((query) => query.refetch()));
  };

  return (
    <div className="cortex-admin-ops dashboard-page">
      <PageHeading
        eyebrow={t('dashboard.eyebrow')}
        title={t('dashboard.title')}
        description={t('dashboard.description')}
        actions={
          <DashboardHeaderActions
            days={days}
            onChange={setDays}
            isRefreshing={isRefreshing}
            onRefresh={refresh}
          />
        }
      />

      {(statsQuery.isError || runStatusQuery.isError) && (
        <div className="cortex-admin-error" role="alert">
          <p>{t('dashboard.loadError')}</p>
          <button type="button" className="cortex-admin-btn" onClick={refresh}>
            {t('dashboard.retry')}
          </button>
        </div>
      )}

      {/* Tier 1 — 4 KPI cards */}
      <section className="cortex-admin-metric-grid" aria-label={t('dashboard.metrics.label')}>
        {canViewUsers && (
          <>
            <MetricCard
              label={t('dashboard.metrics.totalUsers')}
              value={count(stats?.total)}
              hint={t('dashboard.metrics.totalUsersHint')}
              badge={
                stats?.active !== undefined && (
                  <StatusPill
                    tone="success"
                    label={t('dashboard.metrics.activeBadge', {
                      count: stats.active,
                      value: count(stats.active),
                    })}
                  />
                )
              }
            />
            <MetricCard
              label={t('dashboard.metrics.newUsers')}
              value={count(stats?.newLast7Days)}
              hint={t('dashboard.metrics.newUsersHint')}
            />
          </>
        )}
        <MetricCard
          label={t('dashboard.metrics.totalRuns')}
          value={count(runSummary?.total)}
          hint={
            runSummary
              ? t('dashboard.metrics.runBreakdown', {
                  failed: count(runSummary.failed),
                  running: count(runSummary.running),
                })
              : t('dashboard.metrics.totalRunsHint')
          }
          badge={
            successRate && (
              <StatusPill
                tone="success"
                label={t('dashboard.metrics.successBadge', { rate: successRate })}
              />
            )
          }
        />
        {(canViewSupport || canViewReports) && (
          <MetricCard
            label={t('dashboard.metrics.needsAttention')}
            value={count(needsAttentionTotal)}
            hint={t('dashboard.metrics.needsAttentionHint')}
            badge={
              Boolean(supportSla.data?.overdue) && (
                <StatusPill
                  tone="warning"
                  label={t('dashboard.metrics.slaBadge', {
                    value: count(supportSla.data?.overdue),
                  })}
                />
              )
            }
          />
        )}
      </section>

      {/* Tier 2 — Daily BarSeries (2fr) + Flat SVG Donut (1fr) */}
      <div className="dashboard-charts-grid">
        <section className="cortex-admin-panel">
          <header className="cortex-admin-section-heading">
            <div>
              <h2>{t('dashboard.dailyChart.title', { days })}</h2>
              <p>
                {dailySummary
                  ? t('dashboard.dailyChart.summary', {
                      runs: count(dailySummary.runs),
                      failed: count(dailySummary.failed),
                    })
                  : t('dashboard.dailyChart.description')}
              </p>
            </div>
            <div className="dashboard-chart-legend">
              <span className="dashboard-chart-legend__item">
                <span className="dashboard-chart-legend__dot dashboard-chart-legend__dot--runs" />
                {t('dashboard.dailyChart.legendRuns')}
              </span>
              <span className="dashboard-chart-legend__item">
                <span className="dashboard-chart-legend__dot dashboard-chart-legend__dot--failed" />
                {t('dashboard.dailyChart.legendFailed')}
              </span>
            </div>
          </header>

          {dailyStats.data ? (
            <BarSeries
              points={dailyStats.data}
              label={t('dashboard.dailyChart.ariaLabel', { days })}
              headers={{
                day: t('dashboard.dailyChart.day'),
                runs: t('dashboard.dailyChart.runs'),
                failed: t('dashboard.dailyChart.failed'),
              }}
              formatDay={(day) => day}
              axes={{
                formatCount: (value) => formatNumber(value, locale),
                formatDay: (day) => shortDay.format(new Date(day)),
              }}
            />
          ) : (
            <p className="cortex-admin-stale">{t('dashboard.dailyChart.unavailable')}</p>
          )}
        </section>

        <section className="cortex-admin-panel">
          <header className="cortex-admin-section-heading">
            <div>
              <h2>{t('dashboard.runStatus.title')}</h2>
            </div>
            <Link className="cortex-admin-link" to="/runs">
              {t('dashboard.runStatus.viewRuns')}
            </Link>
          </header>
          {runSummary ? (
            <DashboardDonut
              total={runSummary.total}
              successRateLabel={t('dashboard.runStatus.successRate')}
              chartLabel={t('dashboard.runStatus.title')}
              formatValue={(val) => formatNumber(val, locale)}
              rate={successRate}
              slices={RUN_STATUS_TONES.filter(
                ({ key }) => key !== 'other' || runSummary.other > 0,
              ).map(({ key, tone }) => ({
                key,
                value: runSummary[key],
                tone,
                label: t(`dashboard.runStatus.${key}`),
              }))}
            />
          ) : (
            <p className="cortex-admin-stale">{t('dashboard.runStatus.countsUnavailable')}</p>
          )}
        </section>
      </div>

      {/* Tier 3 — Top Workflows / Ops Health / Recent Failures */}
      <div className="dashboard-ops-grid">
        {canViewWorkflows && (
          <section className="cortex-admin-panel">
            <header className="cortex-admin-section-heading">
              <div>
                <h2>{t('dashboard.topWorkflows.title')}</h2>
              </div>
              <Link className="cortex-admin-link" to="/workflows">
                {t('dashboard.topWorkflows.viewAll')}
              </Link>
            </header>
            {topWorkflowsQuery.isPending && (
              <output className="cortex-admin-loading">
                {t('dashboard.topWorkflows.loading')}
              </output>
            )}
            {topWorkflowsQuery.isError && (
              <p className="cortex-admin-stale" role="alert">
                {t('dashboard.topWorkflows.loadError')}
              </p>
            )}
            {topWorkflowsQuery.isSuccess && topWorkflows.length === 0 && (
              <p className="cortex-admin-stale">{t('dashboard.topWorkflows.empty')}</p>
            )}
            {topWorkflows.length > 0 && (
              <ul className="dashboard-top-list">
                {topWorkflows.map((wf) => {
                  const pct = Math.round((wf.runsLast7Days / maxWorkflowRuns) * 100);
                  return (
                    <li key={wf.id} className="dashboard-top-list__row">
                      <div className="dashboard-top-list__head">
                        <Link className="cortex-admin-link" to={`/workflows/${wf.id}`}>
                          {wf.name}
                        </Link>
                        <strong>{formatNumber(wf.runsLast7Days, locale)}</strong>
                      </div>
                      <div className="dashboard-top-list__bar" aria-hidden="true">
                        <span className="dashboard-top-list__fill" style={{ width: `${pct}%` }} />
                      </div>
                    </li>
                  );
                })}
              </ul>
            )}
          </section>
        )}

        <section className="cortex-admin-panel">
          <header className="cortex-admin-section-heading">
            <div>
              <h2>{t('dashboard.opsHealth.title')}</h2>
              <p>{t('dashboard.opsHealth.description')}</p>
            </div>
            <Link className="cortex-admin-link" to="/media-jobs">
              {t('dashboard.opsHealth.viewMedia')}
            </Link>
          </header>
          <ul className="dashboard-health-list">
            <li className="dashboard-health-list__item dashboard-health-list__media">
              <span>{t('dashboard.opsHealth.mediaQueue')}</span>
              <div className="dashboard-health-list__badges">
                <StatusPill
                  tone="info"
                  label={t('dashboard.opsHealth.mediaRunningCount', {
                    value: count(mediaRunningQuery.data?.total),
                  })}
                />
                <StatusPill
                  tone="muted"
                  label={t('dashboard.opsHealth.mediaPendingCount', {
                    value: count(mediaPendingQuery.data?.total),
                  })}
                />
              </div>
            </li>
            {canViewSupport && (
              <li className="dashboard-health-list__item">
                <Link className="cortex-admin-link" to="/support/requests">
                  {t('dashboard.opsHealth.supportOpen')}
                </Link>
                <StatusPill tone="warning" label={count(supportOpenCount.data)} />
              </li>
            )}
            {canViewReports && (
              <li className="dashboard-health-list__item">
                <Link className="cortex-admin-link" to="/workflow-reports">
                  {t('dashboard.opsHealth.reportsPending')}
                </Link>
                <StatusPill tone="error" label={count(pendingReportsQuery.data?.total)} />
              </li>
            )}
          </ul>
        </section>

        <section className="cortex-admin-panel">
          <header className="cortex-admin-section-heading">
            <div>
              <h2>{t('dashboard.failures.title')}</h2>
            </div>
            <Link className="cortex-admin-link" to="/runs">
              {t('dashboard.failures.allRuns')}
            </Link>
          </header>
          {failedRuns.isLoading && (
            <output className="cortex-admin-loading">{t('dashboard.failures.loading')}</output>
          )}
          {failedRuns.isError && (
            <div className="cortex-admin-error">
              <p role="alert">{t('dashboard.failures.loadError')}</p>
              <button
                type="button"
                className="cortex-admin-btn"
                onClick={() => void failedRuns.refetch()}
              >
                {t('dashboard.failures.retry')}
              </button>
            </div>
          )}
          {failedRuns.data && failedItems.length === 0 && (
            <EmptyState
              title={t('dashboard.failures.empty')}
              description={t('dashboard.failures.emptyHint')}
            />
          )}
          {failedItems.length > 0 && (
            <ul className="cortex-admin-failure-list">
              {failedItems.map((run) => (
                <li key={run.id}>
                  <div>
                    <Link className="cortex-admin-link" to={`/runs/${run.id}`}>
                      <strong>{run.workflowName}</strong>
                    </Link>
                    <span>{run.ownerEmail ?? t('runs.deletedUser')}</span>
                    <small>{t('dashboard.failures.note')}</small>
                  </div>
                  <Timestamp value={run.startedAt} />
                </li>
              ))}
            </ul>
          )}
        </section>
      </div>
    </div>
  );
}
