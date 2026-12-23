import type { RunResponse, RunStepResponse } from '@flow-cortex/api-client';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { activeLocale } from '../../../lib/i18n';
import { CreditsRefusal } from '../../credits/CreditsRefusal';
import { formatCredits } from '../../credits/formatCredits';
import { isAdVideoRun } from '../../workflow/ad-video/adVideoSchemas';
import { resumeProblem } from '../../workflow/runResume/errorMap';
import { HUMAN_STEP_TYPES } from '../../workflow/stepDisplay';
import { useCapabilitiesQuery } from '../../workflow/useCapabilities';
import { useRetryStep } from '../../workflow/useRunResume';
import { runQueryOptions } from './runQuery';

interface RetryStepProps {
  runId: string;
  run: RunResponse;
  step: RunStepResponse;
  /** The step's name as the card shows it. */
  name: string;
  /** The step was accepted for another attempt, so this control is about to go. */
  onRetried: () => void;
}

/**
 * Runs a failed step again once the member confirmed its price, under the same rules as the run page. The
 * price is read again on every press that would run it, "Run anyway" included: when it is not the one the
 * member was asked about, the new one is shown and nothing runs until the next press.
 */
export function RetryStep({ runId, run, step, name, onRetried }: Readonly<RetryStepProps>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const capabilities = useCapabilitiesQuery();
  const retry = useRetryStep(runId);
  const check = useMutation({ mutationFn: () => queryClient.fetchQuery(runQueryOptions(runId)) });
  const [confirming, setConfirming] = useState(false);
  /** The price the member is asked about; a reload of the run in the background does not move it. */
  const [price, setPrice] = useState<number | null>(null);
  const [repriced, setRepriced] = useState(false);
  const sending = useRef(false);
  const groupRef = useRef<HTMLDivElement>(null);
  const openRef = useRef<HTMLButtonElement>(null);
  const wasConfirming = useRef(false);

  // Focus goes to the question, not to its "run" button, so a repeated key press spends nothing.
  useEffect(() => {
    if (confirming) groupRef.current?.focus();
    else if (wasConfirming.current) openRef.current?.focus();
    wasConfirming.current = confirming;
  }, [confirming]);

  const stepId = step.id;
  const retryable =
    run.status === 'error' && step.failure?.retryable === true && step.failure.recovery === 'retry';
  if (!stepId || !retryable || HUMAN_STEP_TYPES.has(step.type ?? '')) return null;
  // Without the capabilities (loading or failed) the run may be an Ad Video, which its own page handles.
  if (!capabilities.data || isAdVideoRun(run, capabilities.data.adVideoWorkflowId)) return null;

  const problem = retry.isError ? resumeProblem(retry.error, 'retry', t) : undefined;
  const busy = check.isPending || retry.isPending;
  const amount = price === null ? null : formatCredits(price, activeLocale());
  const creditsOn = (step.chargedCredits ?? null) !== null || price !== null;
  const over =
    problem?.effect === 'gone' ||
    problem?.effect === 'hideRetry' ||
    problem?.effect === 'hideRetryReset';

  const send = async (acknowledgeCost: boolean) => {
    if (sending.current) return;
    sending.current = true;
    setRepriced(false);
    retry.reset();
    try {
      const fresh = (await check.mutateAsync()).steps?.find((item) => item.id === stepId);
      if (fresh?.status !== 'error') return;
      const freshPrice = fresh.estimatedCredits ?? null;
      if (freshPrice !== price) {
        setPrice(freshPrice);
        setRepriced(true);
        return;
      }
      await retry.mutateAsync({ stepId, ...(acknowledgeCost ? { acknowledgeCost: true } : {}) });
      onRetried();
    } catch {
      // Both refusals are shown from their mutation's state.
    } finally {
      sending.current = false;
    }
  };

  if (!confirming) {
    return (
      <button
        ref={openRef}
        type="button"
        className="chat-button"
        aria-label={t('chat.run.retryStepNamed', { name })}
        onClick={() => {
          setPrice(step.estimatedCredits ?? null);
          setConfirming(true);
        }}
      >
        {t('chat.run.retryStep')}
      </button>
    );
  }

  return (
    <div
      ref={groupRef}
      className="chat-card__retry"
      role="group"
      tabIndex={-1}
      aria-label={t('chat.run.retryStepNamed', { name })}
    >
      {creditsOn && !over && (
        <p className="chat-card__cost">
          {amount === null ? t('chat.run.noPrice') : t('credits.estimatedCost', { amount })}
        </p>
      )}
      {repriced && (
        <p role="alert" className="form-error">
          {amount === null ? t('chat.card.repricedGeneric') : t('chat.card.repriced', { amount })}
        </p>
      )}
      {check.isError && (
        <p role="alert" className="form-error">
          {t('chat.run.loadFailed')}
        </p>
      )}
      {problem?.credits && (
        <>
          <CreditsRefusal
            message={problem.message}
            busy={busy}
            onRunAnyway={problem.credits.canAcknowledge ? () => void send(true) : undefined}
          />
          {!problem.credits.canAcknowledge && (
            <Link className="chat-link" to="/profile">
              {t('runResume.errors.topUp')}
            </Link>
          )}
        </>
      )}
      {problem && !problem.credits && (
        <p role="alert" className="form-error">
          {[problem.message, problem.detail].filter(Boolean).join(' ')}
        </p>
      )}
      {!over && (
        <div className="chat-edit__row">
          <button
            type="button"
            className="chat-button"
            disabled={busy}
            onClick={() => {
              setRepriced(false);
              check.reset();
              retry.reset();
              setConfirming(false);
            }}
          >
            {t('chat.run.cancelRetry')}
          </button>
          <button
            type="button"
            className="chat-button chat-button--primary"
            disabled={busy}
            aria-busy={busy}
            onClick={() => void send(false)}
          >
            {busy ? t('chat.card.running') : t('chat.run.confirmRetry')}
          </button>
        </div>
      )}
    </div>
  );
}
