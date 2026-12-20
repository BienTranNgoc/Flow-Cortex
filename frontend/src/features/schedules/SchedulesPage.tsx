import type { ListSchedulesStatus, ScheduleListItem } from '@flow-cortex/api-client';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { PageContainer } from '../../app/layout/PageContainer';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { RunsHubHeader } from '../runHistory/RunsHubHeader';
import { scheduleProblem } from './errorMap';
import { PauseReasonLine } from './PauseReasonLine';
import { formatNextRun } from './schedulePanelRules';
import {
  SCHEDULES_PAGE_SIZE,
  scheduleKeys,
  useMySchedules,
  useToggleScheduleStatus,
} from './useSchedules';
import './schedules.css';

type Filter = 'all' | ListSchedulesStatus;

const FILTERS: readonly Filter[] = ['all', 'active', 'paused'];

function whenText(item: ScheduleListItem, t: ReturnType<typeof useTranslation>['t']): string {
  const frequency = t(`schedules.frequency.${item.frequency}`);
  if (item.frequency === 'weekly' && item.dayOfWeek) {
    return t('schedules.summary.whenWeekly', {
      frequency,
      day: t(`schedules.weekday.${item.dayOfWeek}`),
      time: item.time,
    });
  }
  if (item.frequency === 'monthly' && item.dayOfMonth != null) {
    return t('schedules.summary.whenMonthly', { frequency, day: item.dayOfMonth, time: item.time });
  }
  return t('schedules.summary.when', { frequency, time: item.time });
}

/** `/runs/schedules`: every schedule of the member, 20 per page, with a status filter and Pause or Resume per row. */
export function SchedulesPage() {
  const { t } = useTranslation();
  const client = useQueryClient();
  const filterId = useId();
  const [filter, setFilter] = useState<Filter>('all');
  const [page, setPage] = useState(0);
  const [problem, setProblem] = useState<string | null>(null);
  const [pendingId, setPendingId] = useState<string | null>(null);
  const list = useMySchedules(filter === 'all' ? undefined : filter, page);
  const toggle = useToggleScheduleStatus();
  const data = list.data;
  const pages = data ? Math.max(1, Math.ceil(data.total / SCHEDULES_PAGE_SIZE)) : 1;

  function change(next: Filter) {
    setFilter(next);
    setPage(0);
    setProblem(null);
  }

  function flip(item: ScheduleListItem) {
    const pause = item.status === 'active';
    setProblem(null);
    setPendingId(item.id);
    toggle.mutate(
      { workflowId: item.workflowId, pause },
      {
        onError: (error) => {
          const shown = scheduleProblem(error, pause ? 'pause' : 'resume', t);
          setProblem(shown.detail ? `${shown.message} ${shown.detail}` : shown.message);
          if (shown.effect === 'refetch') {
            void client.invalidateQueries({ queryKey: scheduleKeys.mineRoot });
          } else if (shown.effect === 'turnedOff' || shown.effect === 'retry') {
            void client.invalidateQueries({ queryKey: ['features'] });
          }
        },
        onSettled: () => setPendingId(null),
      },
    );
  }

  return (
    <PageContainer variant="directory" className="sched-page">
      <RunsHubHeader page="schedules" />
      <div className="page-toolbar runs-hub-toolbar">
        <div className="sched-field">
          <label htmlFor={filterId}>{t('schedules.page.filter')}</label>
          <select
            id={filterId}
            className="sched-select"
            value={filter}
            onChange={(event) => change(event.target.value as Filter)}
          >
            {FILTERS.map((value) => (
              <option key={value} value={value}>
                {t(
                  value === 'all'
                    ? 'schedules.page.filterAll'
                    : value === 'active'
                      ? 'schedules.page.filterActive'
                      : 'schedules.page.filterPaused',
                )}
              </option>
            ))}
          </select>
        </div>
        {data && (
          <p className="runs-hub-toolbar__count">
            {t('runHistory.page.total', { n: formatNumber(data.total, activeLocale()) })}
          </p>
        )}
      </div>
      {problem && (
        <p role="alert" className="sched-error">
          {problem}
        </p>
      )}
      <section aria-label={t('schedules.page.listLabel')} aria-busy={list.isFetching}>
        {list.isPending && (
          <BusyRegion label={t('schedules.page.loading')}>
            <Skeleton shape="row" count={4} />
          </BusyRegion>
        )}
        {list.isError && !data && (
          <StatusBlock
            kind="error"
            message={t('schedules.errors.failed')}
            action={{ label: t('schedules.page.retry'), onClick: () => void list.refetch() }}
          />
        )}
        {data && data.items.length === 0 && (
          <StatusBlock
            kind="empty"
            message={t(filter === 'all' ? 'schedules.page.empty' : 'schedules.page.emptyFiltered')}
            action={
              filter === 'all'
                ? { label: t('schedules.page.emptyAction'), to: '/workflows' }
                : undefined
            }
          />
        )}
        {data && data.items.length > 0 && (
          <ul className="sched-page__list">
            {data.items.map((item) => {
              const next = formatNextRun(item.nextRunLocal);
              const paused = item.status === 'paused';
              return (
                <li key={item.id} className="page-card sched-page__row">
                  <div className="sched-page__content">
                    <div className="sched-page__main">
                      <Link
                        className="sched-link sched-page__name"
                        to={`/workflows/${item.workflowId}`}
                        aria-label={t('schedules.page.openWorkflow', { name: item.workflowName })}
                      >
                        {item.workflowName}
                      </Link>
                      <span className={`sched-badge sched-badge--${item.status}`}>
                        {t(`schedules.status.${item.status}`)}
                      </span>
                    </div>
                    <div className="sched-page__timing">
                      <p>{whenText(item, t)}</p>
                      <p>
                        {paused || !next
                          ? t('schedules.page.noNextRun')
                          : t('schedules.summary.nextRun', { when: next, timezone: item.timezone })}
                      </p>
                    </div>
                    <PauseReasonLine
                      status={item.status}
                      reason={item.pauseReason}
                      className="sched-pause-reason"
                    />
                  </div>
                  <div className="sched-actions">
                    <button
                      type="button"
                      className={paused ? 'sched-btn sched-btn--primary' : 'sched-btn'}
                      disabled={pendingId === item.id}
                      aria-busy={pendingId === item.id}
                      onClick={() => flip(item)}
                    >
                      {t(paused ? 'schedules.summary.resume' : 'schedules.summary.pause')}
                    </button>
                  </div>
                </li>
              );
            })}
          </ul>
        )}
      </section>
      {data && pages > 1 && (
        <nav className="sched-pager" aria-label={t('schedules.page.pager')}>
          <button
            type="button"
            className="sched-btn sched-btn--quiet"
            disabled={page === 0}
            onClick={() => setPage((value) => Math.max(0, value - 1))}
          >
            {t('schedules.page.previous')}
          </button>
          <span aria-live="polite">{t('schedules.page.pageOf', { page: page + 1, pages })}</span>
          <button
            type="button"
            className="sched-btn sched-btn--quiet"
            disabled={page + 1 >= pages}
            onClick={() => setPage((value) => value + 1)}
          >
            {t('schedules.page.next')}
          </button>
        </nav>
      )}
    </PageContainer>
  );
}
