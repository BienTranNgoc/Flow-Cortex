import type { ScheduleResponse } from '@flow-cortex/api-client';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useModalDialog } from '../../lib/useModalDialog';
import { scheduleProblem, type ScheduleProblem, type ScheduleRoute } from './errorMap';
import { PauseReasonLine } from './PauseReasonLine';
import { formatNextRun } from './schedulePanelRules';
import {
  useDeleteSchedule,
  usePauseSchedule,
  useResumeSchedule,
  useRunScheduleNow,
} from './useSchedules';
import './schedules.css';

export interface ScheduleReports {
  /** A refused call: the panel shows it and applies its follow-up; `retry` repeats the call. */
  readonly onProblem: (problem: ScheduleProblem, retry?: () => void) => void;
  /** A call started: the previous alert is dismissed. */
  readonly onClear: () => void;
}

interface ScheduleSummaryProps extends ScheduleReports {
  readonly workflowId: string;
  readonly schedule: ScheduleResponse;
}

/** `Daily at 08:00`, `Weekly on Monday at 08:15` or `Monthly on day 3 at 08:00`. */
function whenText(schedule: ScheduleResponse, t: ReturnType<typeof useTranslation>['t']) {
  const frequency = t(`schedules.frequency.${schedule.frequency}`);
  if (schedule.frequency === 'weekly' && schedule.dayOfWeek) {
    return t('schedules.summary.whenWeekly', {
      frequency,
      day: t(`schedules.weekday.${schedule.dayOfWeek}`),
      time: schedule.time,
    });
  }
  if (schedule.frequency === 'monthly' && schedule.dayOfMonth != null) {
    return t('schedules.summary.whenMonthly', {
      frequency,
      day: schedule.dayOfMonth,
      time: schedule.time,
    });
  }
  return t('schedules.summary.when', { frequency, time: schedule.time });
}

/** The saved schedule: status, next run in its own zone, and Pause or Resume, Run now and Delete. */
export function ScheduleSummary({
  workflowId,
  schedule,
  onProblem,
  onClear,
}: Readonly<ScheduleSummaryProps>) {
  const { t } = useTranslation();
  const pause = usePauseSchedule(workflowId);
  const resume = useResumeSchedule(workflowId);
  const runNow = useRunScheduleNow(workflowId);
  const remove = useDeleteSchedule(workflowId);
  const [confirming, setConfirming] = useState(false);
  const cancelRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(confirming, cancelRef);
  const titleId = useId();
  const textId = useId();
  const paused = schedule.status === 'paused';
  const next = formatNextRun(schedule.nextRunLocal);

  function run(
    route: ScheduleRoute,
    mutation: { mutate: (variables: undefined, options: { onError: (e: unknown) => void }) => void },
  ) {
    const attempt = () => {
      onClear();
      mutation.mutate(undefined, {
        onError: (error) => onProblem(scheduleProblem(error, route, t), attempt),
      });
    };
    attempt();
  }

  const busy = pause.isPending || resume.isPending || runNow.isPending || remove.isPending;

  return (
    <div className="sched-summary">
      <h3 className="sched-summary__title">{t('schedules.summary.title')}</h3>
      <p className="sched-summary__line">
        <span className={`sched-badge sched-badge--${schedule.status}`}>
          {t(`schedules.status.${schedule.status}`)}
        </span>{' '}
        <span>{whenText(schedule, t)}</span>
      </p>
      <p className="sched-summary__next">
        {paused || !next
          ? t('schedules.summary.noNextRun')
          : t('schedules.summary.nextRun', { when: next, timezone: schedule.timezone })}
      </p>
      <PauseReasonLine status={schedule.status} reason={schedule.pauseReason} className="sched-pause-reason" />
      <div className="sched-actions">
        {paused ? (
          <button
            type="button"
            className="sched-btn"
            disabled={busy}
            aria-busy={resume.isPending}
            onClick={() => run('resume', resume)}
          >
            {t('schedules.summary.resume')}
          </button>
        ) : (
          <button
            type="button"
            className="sched-btn"
            disabled={busy}
            aria-busy={pause.isPending}
            onClick={() => run('pause', pause)}
          >
            {t('schedules.summary.pause')}
          </button>
        )}
        <button
          type="button"
          className="sched-btn sched-btn--quiet"
          disabled={busy}
          aria-busy={runNow.isPending}
          onClick={() => run('runNow', runNow)}
        >
          {t('schedules.summary.runNow')}
        </button>
        <button
          type="button"
          className="sched-btn sched-btn--quiet"
          // Not `disabled` while the delete is pending: focus returns here when the dialog closes.
          aria-busy={remove.isPending}
          onClick={() => {
            if (!remove.isPending) setConfirming(true);
          }}
        >
          {t('schedules.summary.delete')}
        </button>
      </div>
      <dialog
        ref={dialogRef}
        className="sched-dialog"
        aria-labelledby={titleId}
        aria-describedby={textId}
        onClose={() => setConfirming(false)}
      >
        <h3 id={titleId}>{t('schedules.deleteDialog.title')}</h3>
        <p id={textId}>{t('schedules.deleteDialog.text')}</p>
        <div className="sched-actions">
          <button
            ref={cancelRef}
            type="button"
            className="sched-btn sched-btn--quiet"
            onClick={() => setConfirming(false)}
          >
            {t('schedules.deleteDialog.cancel')}
          </button>
          <button
            type="button"
            className="sched-btn"
            onClick={() => {
              setConfirming(false);
              run('delete', remove);
            }}
          >
            {t('schedules.deleteDialog.confirm')}
          </button>
        </div>
      </dialog>
    </div>
  );
}
