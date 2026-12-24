import type { RunStepResponse } from '@flow-cortex/api-client';
import { Clock } from '@phosphor-icons/react';
import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';
import { useElapsedClock } from './useElapsedClock';
import { describeVendorWait, type VendorWaitText } from './vendorWaitText';

interface StepActivityCardProps {
  step: RunStepResponse;
  stepTitle: string;
  productName?: string | undefined;
  isFilm?: boolean | undefined;
}

function runningSentence(
  stepType: string | undefined,
  productName: string | undefined,
  isFilm: boolean,
  t: TFunction,
): string {
  switch (stepType) {
    case 'generate_script':
      return productName
        ? t('workflow.step.activity.running.generate_script_named', { name: productName })
        : t('workflow.step.activity.running.generate_script');
    case 'generate_storyboard':
      return t('workflow.step.activity.running.generate_storyboard');
    case 'generate_speech':
      return t('workflow.step.activity.running.generate_speech');
    case 'generate_video':
      return t(
        isFilm
          ? 'workflow.step.activity.running.generate_video_film'
          : 'workflow.step.activity.running.generate_video',
      );
    case 'render_video':
      return t('workflow.step.activity.running.render_video');
    case 'concat_video':
      return t('workflow.step.activity.running.concat_video');
    default:
      return t('workflow.step.activity.running.fallback');
  }
}

function vendorWaitSentence(wait: VendorWaitText, t: TFunction): string {
  return wait.params ? t(wait.sentenceKey, wait.params) : t(wait.sentenceKey);
}

/** Minimalist activity panel shown while a Ad Video step is actively running or queued. */
export function StepActivityCard({
  step,
  stepTitle,
  productName,
  isFilm = false,
}: Readonly<StepActivityCardProps>) {
  const { t } = useTranslation();
  const isRunning = step.status === 'running';
  const elapsed = useElapsedClock(step.pickedUpAt ?? step.startedAt, step.finishedAt, isRunning);

  if (isRunning) {
    const waitingPickup = !step.pickedUpAt;
    const vendorWait =
      step.type === 'generate_video' && step.vendorWait ? describeVendorWait(step.vendorWait) : null;
    // The provider's estimate is a range, not a measure of progress: the bar stays indeterminate.
    const hasPercent =
      typeof step.progressPercent === 'number' && !waitingPickup && vendorWait === null;
    const heading = step.stepOrder !== undefined ? `${step.stepOrder}. ${stepTitle}` : stepTitle;

    return (
      <div className="pv-activity-card">
        <div className="pv-activity-head">
          <h3 className="pv-activity-title">{heading}</h3>
          {elapsed && (
            <span className="pv-activity-elapsed">
              <Clock size={14} aria-hidden="true" />
              {t('workflow.step.activity.elapsed', { time: elapsed })}
            </span>
          )}
        </div>

        {hasPercent ? (
          <div className="run-step-progress">
            <progress
              max={100}
              value={step.progressPercent}
              aria-label={t('workflow.step.progress', { order: step.stepOrder })}
            />
            <span>{`${step.progressPercent}%`}</span>
          </div>
        ) : (
          <div
            className="pv-indeterminate-track"
            role="progressbar"
            aria-label={t('workflow.step.progress', { order: step.stepOrder })}
          >
            <div className="pv-indeterminate-bar" />
          </div>
        )}

        {/* The live region is mounted for the whole running clip step (empty until vendorWait
            arrives) so the first wait text is an update to an existing live region and gets
            announced. It holds the phase sentence only: the estimate counts down every minute and
            sits beside it, outside the region, so it is read on demand and never announced. */}
        {step.type === 'generate_video' && (
          <div className={vendorWait ? 'pv-activity-line pv-activity-wait' : 'pv-activity-wait--idle'}>
            <div className="pv-activity-live" aria-live="polite">
              {vendorWait && vendorWaitSentence(vendorWait, t)}
            </div>
            {vendorWait?.eta != null && (
              <>
                {' '}
                <span>{t('workflow.step.activity.wait.etaSuffix', { range: vendorWait.eta })}</span>
              </>
            )}
          </div>
        )}
        {vendorWait ? (
          vendorWait.closeHint && (
            <p className="pv-activity-line pv-activity-hint">
              {t('workflow.step.activity.wait.closeHint')}
            </p>
          )
        ) : (
          <p className="pv-activity-line">
            {waitingPickup
              ? t('workflow.step.activity.waitingPickup')
              : runningSentence(step.type, productName, isFilm, t)}
          </p>
        )}
      </div>
    );
  }

  if (step.status === 'pending' || !step.status) {
    const heading = step.stepOrder !== undefined ? `${step.stepOrder}. ${stepTitle}` : stepTitle;
    const pendingKey =
      step.type === 'APPROVAL_CHECKPOINT'
        ? 'workflow.step.activity.pending.APPROVAL_CHECKPOINT'
        : 'workflow.step.activity.pending.default';

    return (
      <div className="pv-activity-card pv-activity-card--pending">
        <div className="pv-activity-head">
          <h3 className="pv-activity-title">{heading}</h3>
          <span className="run-step-status" data-state="pending">
            {t('workflow.step.state.pending')}
          </span>
        </div>
        <p className="pv-activity-line">{t(pendingKey)}</p>
      </div>
    );
  }

  return null;
}
