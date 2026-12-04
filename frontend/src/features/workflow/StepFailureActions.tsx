import type { RunStepResponse } from '@flow-cortex/api-client';
import { useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { CreditsRefusal } from '../credits/CreditsRefusal';
import { resumeProblem } from './runResume/errorMap';
import { HUMAN_STEP_TYPES } from './stepDisplay';
import { useExecuteStep, useResetStep, useRetryStep } from './useRunResume';
import './runResume/runResume.css';

type Action = 'retry' | 'reset' | 'execute';

interface StepFailureActionsProps {
  readonly runId: string;
  readonly step: RunStepResponse;
  /** Every step of the run, to tell whether this one is the first that has not completed. */
  readonly steps: readonly RunStepResponse[];
  readonly runStatus: string | undefined;
  readonly workflowId: string | undefined;
  readonly isProductVideo: boolean;
}

function isNextToExecute(step: RunStepResponse, steps: readonly RunStepResponse[]): boolean {
  const first = [...steps]
    .sort((a, b) => (a.stepOrder ?? 0) - (b.stepOrder ?? 0))
    .find((candidate) => (candidate.status ?? 'pending') !== 'completed');
  return first?.id !== undefined && first.id === step.id;
}

/**
 * Retry, Reset and Execute for a failed or reset step of a failed run, in the step detail's
 * failure-actions slot. Nothing renders for a human step or a Product Video run. A refusal for
 * credits shows the shared credits block, and "Run anyway" repeats the same action with the
 * acknowledgement.
 */
export function StepFailureActions({
  runId,
  step,
  steps,
  runStatus,
  workflowId,
  isProductVideo,
}: Readonly<StepFailureActionsProps>) {
  const { t } = useTranslation();
  const retry = useRetryStep(runId);
  const reset = useResetStep(runId);
  const execute = useExecuteStep(runId);
  const [last, setLast] = useState<Action>();
  // `isPending` lands a render later than a second press of a double click.
  const sending = useRef(false);

  const mutations = { retry, reset, execute };
  const active = last ? mutations[last] : undefined;
  const pending = retry.isPending || reset.isPending || execute.isPending;
  const problem = active?.isError && last ? resumeProblem(active.error, last, t) : undefined;

  const stepId = step.id;
  const status = step.status ?? 'pending';
  const human = HUMAN_STEP_TYPES.has(step.type ?? '');
  if (!stepId || human || isProductVideo) return null;

  const failed = status === 'error';
  const retryable = failed && step.failure?.retryable === true;
  // The run or its workflow is gone: no action can work, only the message stays.
  const gone = problem?.effect === 'gone';
  const canRetry =
    !gone && retryable && step.failure?.recovery === 'retry' && problem?.effect !== 'hideRetry';
  const canReset = !gone && retryable && problem?.effect !== 'hideRetryReset';
  const canExecute =
    !gone && status === 'pending' && runStatus === 'error' && isNextToExecute(step, steps);
  const showRetry = canRetry && problem?.effect !== 'hideRetryReset';
  if (!showRetry && !canReset && !canExecute && !problem) return null;

  const send = (action: Action, acknowledgeCost: boolean) => {
    if (sending.current) return;
    sending.current = true;
    setLast(action);
    mutations[action].mutate(
      { stepId, ...(acknowledgeCost ? { acknowledgeCost: true } : {}) },
      {
        onSettled: () => {
          sending.current = false;
        },
      },
    );
  };

  const labels: Record<Action, string> = {
    retry: t('runResume.step.retry'),
    reset: t('runResume.step.reset'),
    execute: t('runResume.step.execute'),
  };
  const shown = (
    [
      ['retry', showRetry],
      ['reset', canReset],
      ['execute', canExecute],
    ] as const
  )
    .filter(([, visible]) => visible)
    .map(([action]) => action);

  const button = (action: Action, label: string) => (
    <button
      key={action}
      type="button"
      className="btn-secondary run-resume-btn"
      aria-busy={pending}
      disabled={pending}
      onClick={() => send(action, false)}
    >
      {label}
    </button>
  );

  return (
    <div
      className="run-step-failure-actions run-resume-actions"
      role="group"
      aria-label={t('runResume.step.actionsLabel')}
    >
      {shown.map((action) => button(action, labels[action]))}
      {problem?.credits && last && last !== 'reset' ? (
        <>
          <CreditsRefusal
            message={problem.message}
            busy={pending}
            onRunAnyway={problem.credits.canAcknowledge ? () => send(last, true) : undefined}
          />
          {!problem.credits.canAcknowledge && (
            <Link className="action-link run-resume-link" to="/profile">
              {t('runResume.errors.topUp')}
            </Link>
          )}
        </>
      ) : (
        problem && (
          <div role="alert" className="run-step-error">
            <p>{problem.message}</p>
            {problem.detail && <p>{problem.detail}</p>}
            {problem.effect === 'startNew' && workflowId && (
              <Link className="action-link run-resume-link" to={`/workflows/${workflowId}`}>
                {t('runResume.errors.startNew')}
              </Link>
            )}
          </div>
        )
      )}
    </div>
  );
}
