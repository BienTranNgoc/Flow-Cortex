import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { activeLocale } from '../../lib/i18n';
import { SCHEDULES_PAGE_SIZE, useScheduleFires } from './useSchedules';
import './schedules.css';

/**
 * The fire history of one workflow's schedule, newest first, 20 per page. It has its own Skeleton,
 * error block and empty block, so a failure here never hides the schedule summary; Retry reads
 * only the fires. Page 0 is read again every 15 s while this is mounted, inside a polite live
 * region so a new fire is announced.
 */
export function ScheduleFires({ workflowId }: Readonly<{ workflowId: string }>) {
  const { t } = useTranslation();
  const [page, setPage] = useState(0);
  const fires = useScheduleFires(workflowId, page);
  const data = fires.data;
  const pages = data ? Math.max(1, Math.ceil(data.total / SCHEDULES_PAGE_SIZE)) : 1;

  return (
    <section className="sched-fires" aria-label={t('schedules.fires.title')}>
      <h3 className="sched-fires__title">{t('schedules.fires.title')}</h3>
      <div className="sched-fires__region" aria-live="polite">
        {fires.isPending && (
          <BusyRegion label={t('schedules.fires.loading')}>
            <Skeleton shape="row" count={3} />
          </BusyRegion>
        )}
        {fires.isError && !data && (
          <StatusBlock
            kind="error"
            message={t('schedules.errors.failed')}
            action={{ label: t('schedules.fires.retry'), onClick: () => void fires.refetch() }}
          />
        )}
        {data && data.items.length === 0 && (
          <StatusBlock kind="empty" message={t('schedules.fires.empty')} />
        )}
        {data && data.items.length > 0 && (
          <div className="sched-fires__scroll">
            <ul className="sched-fires__list">
              {data.items.map((fire) => (
                <li key={fire.id} className="sched-fires__row">
                  <div className="sched-fires__head">
                    <span className="sched-fires__trigger">
                      {t(`schedules.fires.trigger.${fire.trigger}`)}
                    </span>
                    <span className={`sched-badge sched-badge--${fire.status}`}>
                      {t(`schedules.fires.status.${fire.status}`)}
                    </span>
                    <span className="sched-fires__when">
                      {t('schedules.fires.scheduledAt', {
                        when: new Date(fire.scheduledAt).toLocaleString(activeLocale()),
                      })}
                    </span>
                  </div>
                  {fire.status === 'failed' && fire.errorMessage && (
                    <p className="sched-fires__error">{fire.errorMessage}</p>
                  )}
                  {fire.runId && (
                    <Link
                      className="sched-link"
                      to={`/workflows/${workflowId}/runs/${fire.runId}`}
                    >
                      {t('schedules.fires.openRun')}
                    </Link>
                  )}
                </li>
              ))}
            </ul>
          </div>
        )}
      </div>
      {data && pages > 1 && (
        <nav className="sched-pager" aria-label={t('schedules.fires.pager')}>
          <button
            type="button"
            className="sched-btn sched-btn--quiet"
            disabled={page === 0}
            onClick={() => setPage((value) => Math.max(0, value - 1))}
          >
            {t('schedules.fires.previous')}
          </button>
          <span>{t('schedules.fires.pageOf', { page: page + 1, pages })}</span>
          <button
            type="button"
            className="sched-btn sched-btn--quiet"
            disabled={page + 1 >= pages}
            onClick={() => setPage((value) => value + 1)}
          >
            {t('schedules.fires.next')}
          </button>
        </nav>
      )}
    </section>
  );
}
