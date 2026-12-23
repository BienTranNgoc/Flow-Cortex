import type { RunStepResponse } from '@flow-cortex/api-client';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate } from 'react-router-dom';
import { CreditsRefusal } from '../credits/CreditsRefusal';
import { resumeProblem } from './runResume/errorMap';
import { stepLabel } from './stepDisplay';
import { useRetryRun, type AcknowledgeRun } from './useRunResume';
import './runResume/runResume.css';

interface RetryRunControlProps {
  readonly runId: string;
  readonly workflowId: string | undefined;
  readonly steps: readonly RunStepResponse[];
}

/** The step orders a retry may start from: every earlier step completed. */
function startOrders(steps: readonly RunStepResponse[]): RunStepResponse[] {
  const ordered = [...steps].sort((a, b) => (a.stepOrder ?? 0) - (b.stepOrder ?? 0));
  const offered: RunStepResponse[] = [];
  for (const step of ordered) {
    offered.push(step);
    if ((step.status ?? 'pending') !== 'completed') break;
  }
  return offered;
}

/**
 * "Retry run" with an optional "From step", mounted beside the stop control of a finished run that
 * is not Ad Video. The answer is a new run, which is then opened.
 */
export function RetryRunControl({ runId, workflowId, steps }: Readonly<RetryRunControlProps>) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const retry = useRetryRun(runId);
  const selectId = useId();
  const fieldId = `${selectId}-error`;
  const [from, setFrom] = useState('');
  const sending = useRef(false);
  const problem = retry.isError ? resumeProblem(retry.error, 'retryRun', t) : undefined;

  if (problem?.effect === 'hideControl') return null;

  const send = (acknowledged: AcknowledgeRun) => {
    if (sending.current) return;
    sending.current = true;
    retry.mutate(
      { ...(from === '' ? {} : { fromStepOrder: Number(from) }), ...acknowledged },
      {
        onSuccess: (run) => {
          navigate(`/workflows/${run.workflowId ?? workflowId ?? ''}/runs/${run.id}`);
        },
        onSettled: () => {
          sending.current = false;
        },
      },
    );
  };

  const fieldError = problem?.field === 'fromStepOrder' ? problem.message : undefined;
  const alert = problem && !fieldError && !problem.credits ? problem : undefined;

  // The workflow of the run is gone: a retry cannot start, so only the message stays.
  if (problem?.effect === 'gone') {
    return (
      <div className="run-retry">
        <div role="alert" className="run-step-error run-retry-field">
          <p>{problem.message}</p>
        </div>
      </div>
    );
  }

  return (
    <div className="run-retry">
      <label htmlFor={selectId}>{t('runResume.run.fromStep')}</label>
      <select
        id={selectId}
        className="run-retry-select"
        value={from}
        aria-invalid={fieldError ? true : undefined}
        aria-describedby={fieldError ? fieldId : undefined}
        onChange={(event) => {
          setFrom(event.target.value);
          // A refusal and its confirmation are about the step that was chosen before.
          retry.reset();
        }}
      >
        <option value="">{t('runResume.run.fromStepDefault')}</option>
        {startOrders(steps).map((step) => (
          <option key={step.id ?? step.stepOrder} value={String(step.stepOrder)}>
            {t('runResume.run.fromStepOption', {
              order: step.stepOrder,
              name: stepLabel(step, t, steps),
            })}
          </option>
        ))}
      </select>
      <button
        type="button"
        className="cortex-btn cortex-btn--secondary run-resume-btn"
        aria-busy={retry.isPending}
        disabled={retry.isPending}
        onClick={() => send({})}
      >
        {t('runResume.run.retry')}
      </button>
      {fieldError && (
        <p id={fieldId} role="alert" className="run-step-error run-retry-field">
          {fieldError}
        </p>
      )}
      {problem?.credits && (
        <>
          <CreditsRefusal
            message={problem.message}
            busy={retry.isPending}
            onRunAnyway={
              problem.credits.canAcknowledge
                ? () => send({ ...retry.variables, acknowledgeCost: true })
                : undefined
            }
          />
          {!problem.credits.canAcknowledge && (
            <Link className="action-link run-resume-link" to="/profile">
              {t('runResume.errors.topUp')}
            </Link>
          )}
        </>
      )}
      {alert && (
        <div role="alert" className="run-step-error run-retry-field">
          <p>{alert.message}</p>
          {alert.detail && <p>{alert.detail}</p>}
          {alert.repeatsDelivery && (
            <button
              type="button"
              className="btn-secondary run-resume-btn"
              onClick={() => send({ ...retry.variables, acknowledgeRepeat: true })}
            >
              {t('runResume.run.sendAgain')}
            </button>
          )}
          {alert.effect === 'startNew' && workflowId && (
            <Link className="action-link run-resume-link" to={`/workflows/${workflowId}`}>
              {t('runResume.errors.startNew')}
            </Link>
          )}
        </div>
      )}
    </div>
  );
}
