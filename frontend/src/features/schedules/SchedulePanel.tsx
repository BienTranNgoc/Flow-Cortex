import type { WorkflowResponse } from '@flow-cortex/api-client';
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { useFeaturesQuery } from '../../app/useFeatures';
import { scheduleProblem, type ScheduleProblem } from './errorMap';
import { ScheduleFires } from './ScheduleFires';
import { ScheduleForm } from './ScheduleForm';
import { ScheduleSummary } from './ScheduleSummary';
import { buildPayload, formFromSchedule } from './schedulePanelRules';
import { scheduleKeys, useScheduleQuery, useSetSchedule } from './useSchedules';
import './schedules.css';

interface SchedulePanelProps {
  readonly workflow: WorkflowResponse;
  /** The caller knows which workflow is Ad Video (capabilities id or the fixed id). */
  readonly adVideo: boolean;
}

interface Shown {
  readonly problem: ScheduleProblem;
  readonly retry: (() => void) | undefined;
}

/**
 * The schedule panel of one workflow, mounted after the start form. It renders only while the
 * `schedules` switch is on, the workflow starts from `text` and is not Ad Video; while the
 * features answer is pending it renders nothing and sends nothing. It owns the follow-ups a
 * refusal asks for (design D-6): refetch the schedule, hide the form, remove the panel, or read
 * the features again.
 */
export function SchedulePanel({ workflow, adVideo }: Readonly<SchedulePanelProps>) {
  const { t } = useTranslation();
  const client = useQueryClient();
  const features = useFeaturesQuery();
  const workflowId = workflow.id ?? '';
  const placed =
    features.data?.schedules === true &&
    workflow.startInput === 'text' &&
    !adVideo &&
    workflowId !== '';
  const schedule = useScheduleQuery(workflowId, placed);
  const acknowledge = useSetSchedule(workflowId);
  const [shown, setShown] = useState<Shown | null>(null);
  const [removed, setRemoved] = useState(false);
  const [formHidden, setFormHidden] = useState(false);
  const [gone, setGone] = useState(false);

  if (!placed || removed) return null;

  function applyEffect(problem: ScheduleProblem) {
    switch (problem.effect) {
      case 'refetch':
        void client.invalidateQueries({ queryKey: scheduleKeys.one(workflowId) });
        break;
      case 'hidePanel':
        setRemoved(true);
        break;
      case 'hideForm':
        setFormHidden(true);
        break;
      case 'gone':
        setGone(true);
        break;
      case 'turnedOff':
        setRemoved(true);
        void client.invalidateQueries({ queryKey: ['features'] });
        break;
      case 'retry':
        // A 503 on a write can mean "switched off" too; the features answer settles it.
        void client.invalidateQueries({ queryKey: ['features'] });
        break;
      default:
        break;
    }
  }

  function report(problem: ScheduleProblem, retry?: () => void) {
    applyEffect(problem);
    // A message under an input is shown by that input.
    setShown(Object.keys(problem.fields).length > 0 ? null : { problem, retry });
  }

  const reports = { onProblem: report, onClear: () => setShown(null) };
  const saved = schedule.data ?? null;

  function turnOnAcknowledgement() {
    if (!saved || acknowledge.isPending) return;
    acknowledge.mutate(buildPayload({ ...formFromSchedule(saved), acknowledgeCost: true }, saved.values), {
      onSuccess: () => setShown(null),
      onError: (error) => report(scheduleProblem(error, 'save', t)),
    });
  }

  let body;
  if (gone) {
    body = (
      <StatusBlock
        kind="error"
        message={t('schedules.errors.workflowGone')}
        action={{ label: t('schedules.panel.backToList'), to: '/workflows' }}
      />
    );
  } else if (schedule.isPending) {
    body = (
      <BusyRegion label={t('schedules.panel.loading')}>
        <Skeleton shape="row" count={2} />
      </BusyRegion>
    );
  } else if (schedule.isError) {
    body = (
      <StatusBlock
        kind="error"
        message={t('schedules.errors.failed')}
        action={{ label: t('schedules.panel.retry'), onClick: () => void schedule.refetch() }}
      />
    );
  } else {
    body = (
      <>
        {saved ? (
          <ScheduleSummary workflowId={workflowId} schedule={saved} {...reports} />
        ) : (
          <p className="sched-none">{t('schedules.none')}</p>
        )}
        {shown && (
          <div role="alert" className="sched-alert">
            <p>{shown.problem.message}</p>
            {shown.problem.detail && <p>{shown.problem.detail}</p>}
            {shown.problem.credits?.canAcknowledge === true && (
              <button
                type="button"
                className="sched-btn"
                aria-busy={acknowledge.isPending}
                onClick={turnOnAcknowledgement}
              >
                {t('schedules.errors.ackAction')}
              </button>
            )}
            {shown.problem.credits?.canAcknowledge === false && (
              <Link className="sched-link" to="/profile">
                {t('schedules.errors.topUp')}
              </Link>
            )}
            {shown.problem.effect === 'retry' && shown.retry && (
              <button type="button" className="sched-btn" onClick={shown.retry}>
                {t('schedules.errors.retry')}
              </button>
            )}
          </div>
        )}
        {!formHidden && (
          <ScheduleForm
            key={saved?.updatedAt ?? 'none'}
            workflowId={workflowId}
            schedule={saved}
            fields={workflow.inputFields}
            {...reports}
          />
        )}
      </>
    );
  }

  return (
    <section className="sched-panel" aria-label={t('schedules.panel.title')}>
      <h2 className="sched-panel__title">{t('schedules.panel.title')}</h2>
      {body}
      {!gone && <ScheduleFires workflowId={workflowId} />}
    </section>
  );
}
