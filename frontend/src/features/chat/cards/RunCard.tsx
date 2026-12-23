import type { RunResponse } from '@flow-cortex/api-client';
import { useQuery } from '@tanstack/react-query';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { BusyRegion } from '../../../app/BusyRegion';
import { Skeleton } from '../../../app/Skeleton';
import { activeLocale } from '../../../lib/i18n';
import { stateWord, stepKey, stepLabel, stepState } from '../../workflow/stepDisplay';
import { recoveryKey, stepErrorSentence } from '../../workflow/stepErrorMessages';
import { loadsUnasked, type ListedStatus } from './finishedRuns';
import { RetryStep } from './RetryStep';
import { runQueryOptions } from './runQuery';

const STATUS_KEYS: Record<string, string> = {
  pending: 'chat.run.status.pending',
  running: 'chat.run.status.running',
  waiting_approval: 'chat.run.status.waitingApproval',
  cancelling: 'chat.run.status.cancelling',
  completed: 'chat.run.status.completed',
  error: 'chat.run.status.error',
  cancelled: 'chat.run.status.cancelled',
};

function outputNames(run: RunResponse): string[] {
  return (run.steps ?? []).flatMap((step) => step.outputs.map((output) => output.name));
}

function Loading() {
  const { t } = useTranslation();
  return (
    <BusyRegion label={t('chat.run.loading')} className="chat-card-note">
      <Skeleton shape="row" count={2} />
    </BusyRegion>
  );
}

/** Every step with its state; a failed one says why and offers its retry. */
function RunSteps({
  runId,
  run,
  onRetried,
}: Readonly<{ runId: string; run: RunResponse; onRetried: () => void }>) {
  const { t } = useTranslation();
  const steps = run.steps ?? [];
  if (steps.length === 0) return null;
  const done = steps.filter((step) => step.status === 'completed').length;
  return (
    <>
      <p className="chat-card__progress">{t('chat.run.progress', { done, total: steps.length })}</p>
      <ol className="chat-card__steps">
        {steps.map((step) => {
          const state = stepState(step, steps, run.status);
          const name = stepLabel(step, t, steps);
          const advice = recoveryKey(step.failure?.recovery);
          return (
            <li key={stepKey(step)}>
              {name}: {stateWord(state, t)}
              {state === 'error' && (
                <div className="chat-card__failure">
                  <p className="form-error">
                    {stepErrorSentence(
                      step.errorCode,
                      step.errorMessage,
                      step.mode === 'remote',
                      t,
                      activeLocale(),
                      step.type,
                      step.failure?.category,
                    )}
                    {advice && ` ${t(advice)}`}
                  </p>
                  <RetryStep
                    runId={runId}
                    run={run}
                    step={step}
                    name={name}
                    onRetried={onRetried}
                  />
                </div>
              )}
            </li>
          );
        })}
      </ol>
    </>
  );
}

interface RunCardProps {
  runId: string;
  /** What the run history says of this run; the card loads the steps of a finished one only when opened. */
  listed?: ListedStatus;
}

/** The run a confirmed card started: status and steps from the run itself, kept fresh by the thread's stream. */
export function RunCard({ runId, listed }: Readonly<RunCardProps>) {
  const { t } = useTranslation();
  const stepsId = useId();
  const cardRef = useRef<HTMLElement>(null);
  const [choice, setChoice] = useState<boolean>();
  const query = useQuery({
    ...runQueryOptions(runId),
    enabled: ({ state }) => choice === true || loadsUnasked(listed, state.data),
  });
  const run = query.data;
  // Steps already on screen stay there when the history lists the run as finished meanwhile.
  const open = choice ?? (listed === undefined || run !== undefined);
  const status = run?.status ?? listed;

  const loadFailed = (
    <>
      <p>{t('chat.run.loadFailed')}</p>
      <button type="button" className="chat-button" onClick={() => void query.refetch()}>
        {t('chat.run.retry')}
      </button>
    </>
  );
  if (!run && typeof listed !== 'string') {
    if (query.isPending) return <Loading />;
    return (
      <div className="chat-card chat-card--run" data-tone="error" role="alert">
        {loadFailed}
      </div>
    );
  }

  const statusKey = STATUS_KEYS[status ?? ''];
  const outputs = run?.status === 'completed' ? outputNames(run) : [];
  let runTone: 'active' | 'done' | 'warning' | 'error' = 'active';
  if (status === 'completed') runTone = 'done';
  else if (status === 'waiting_approval') runTone = 'warning';
  else if (status === 'error' || status === 'cancelled') runTone = 'error';

  let details = <Loading />;
  if (run) {
    details = <RunSteps runId={runId} run={run} onRetried={() => cardRef.current?.focus()} />;
  } else if (query.isError && !query.isFetching) {
    details = <div role="alert">{loadFailed}</div>;
  }

  return (
    <section
      ref={cardRef}
      tabIndex={-1}
      className="chat-card chat-card--run"
      data-tone={runTone}
      aria-label={t('chat.run.label')}
    >
      <p className="chat-card__status">
        <span className="chat-card__caption">{t('chat.run.statusLabel')}</span>{' '}
        <strong>{statusKey ? t(statusKey) : t('chat.run.status.other', { status })}</strong>
      </p>
      {typeof listed === 'string' && (
        <button
          type="button"
          className="chat-button chat-card__toggle"
          aria-expanded={open}
          aria-controls={stepsId}
          onClick={() => setChoice(!open)}
        >
          {open ? t('chat.run.hideSteps') : t('chat.run.showSteps')}
        </button>
      )}
      <div id={stepsId} className="chat-card__details" hidden={!open}>
        {open && details}
      </div>
      {status === 'waiting_approval' && (
        <Link to={`/runs/${runId}`} className="chat-link chat-card__review">
          {t('chat.run.review')}
        </Link>
      )}
      {open && outputs.length > 0 && (
        <div className="chat-card__outputs">
          <span className="chat-card__caption">{t('chat.run.outputs')}</span>
          <ul>
            {outputs.map((name) => (
              <li key={name}>{name}</li>
            ))}
          </ul>
        </div>
      )}
      <Link to={`/runs/${runId}`} className="chat-link">
        {status === 'completed' ? t('chat.run.results') : t('chat.run.open')}
      </Link>
    </section>
  );
}
