import type { WorkflowStepResponse } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { stepKey } from './stepDisplay';

const REVIEW_STEP_TYPES = new Set(['APPROVAL_CHECKPOINT', 'review', 'qa_review']);

function stepVisualState(isProblem: boolean, isReview: boolean): 'error' | 'review' | undefined {
  if (isProblem) return 'error';
  if (isReview) return 'review';
  return undefined;
}

interface WorkflowStepTimelineProps {
  readonly steps: readonly WorkflowStepResponse[];
  readonly problemOrder?: number | undefined;
}

export function WorkflowStepTimeline({ steps, problemOrder }: Readonly<WorkflowStepTimelineProps>) {
  const { t } = useTranslation();
  const hasReviewStep = steps.some((step) => step.type !== undefined && REVIEW_STEP_TYPES.has(step.type));

  return (
    <section
      className="wf-detail-card wf-timeline-card"
      aria-label={t('workflow.pipeline.region')}
    >
      <div className="wf-timeline-header">
        <h2 className="wf-timeline-title">{t('workflow.detail.stepsHeading')}</h2>
        <span className="wf-detail-pill wf-detail-pill--neutral">
          {t('workflow.examples.stepCount', { count: steps.length, n: steps.length })}
        </span>
      </div>
      <ol className="wf-timeline-list">
        {steps.map((step, index) => {
          const order = step.stepOrder ?? index + 1;
          const label = step.name ?? t('workflow.step.fallback', { order });
          const isReview = step.type !== undefined && REVIEW_STEP_TYPES.has(step.type);
          const isProblem = problemOrder !== undefined && order === problemOrder;
          const stateAttr = stepVisualState(isProblem, isReview);

          return (
            <li key={stepKey(step)} className="wf-timeline-item" data-state={stateAttr}>
              <div className="wf-timeline-rail" aria-hidden="true">
                <span className="wf-timeline-dot">{order}</span>
                {index < steps.length - 1 && <span className="wf-timeline-line" />}
              </div>
              <div className="wf-timeline-body">
                <div className="wf-timeline-row">
                  <span className="wf-timeline-name">{label}</span>
                  {isReview && !isProblem && (
                    <span className="wf-detail-pill wf-detail-pill--warning">
                      {t('workflow.detail.stepNeedsReview')}
                    </span>
                  )}
                  {isProblem && (
                    <span className="wf-detail-pill wf-detail-pill--danger">
                      {t('workflow.pipeline.notConfigured')}
                    </span>
                  )}
                </div>
              </div>
            </li>
          );
        })}
      </ol>
      {hasReviewStep && (
        <p className="wf-timeline-note">{t('workflow.detail.reviewPauseNote')}</p>
      )}
    </section>
  );
}
