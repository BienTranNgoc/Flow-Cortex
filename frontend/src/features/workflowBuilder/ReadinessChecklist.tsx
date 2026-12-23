import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { WorkflowStepResponse } from '@flow-cortex/api-client';
import { BusyRegion } from '../../app/BusyRegion';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { stepDisplayName } from './stepCatalog';
import { useReadiness } from './useReadiness';
import './WorkflowBuilderPage.css';

/** The checklist's element id, so the Publish reason can move focus to it. */
export const READINESS_ID = 'wb-readiness';

interface ReadinessChecklistProps {
  readonly workflowId: string;
  readonly steps: readonly WorkflowStepResponse[];
  /** Selects the step a fault names. */
  readonly onGoToStep: (stepId: string) => void;
  /** Opens the palette, for a workflow with no steps. */
  readonly onAddStep: () => void;
}

/** What stops the draft from running, one line per fault, or "Ready to run"; then what may still fail a run. */
export function ReadinessChecklist({
  workflowId,
  steps,
  onGoToStep,
  onAddStep,
}: Readonly<ReadinessChecklistProps>) {
  const { t } = useTranslation();
  const readiness = useReadiness(workflowId);
  const count = readiness.data?.faults.length;
  const [announcement, setAnnouncement] = useState('');
  const previous = useRef<number | undefined>(undefined);

  // The polite region speaks only when the number of faults changes, never on the first answer.
  useEffect(() => {
    if (count === undefined) return;
    if (previous.current !== undefined && previous.current !== count) {
      setAnnouncement(
        count === 0
          ? t('workflowBuilder.readiness.ready')
          : t('workflowBuilder.readiness.fix', { count }),
      );
    }
    previous.current = count;
  }, [count, t]);

  if (readiness.isError) {
    return (
      <StatusBlock
        kind="error"
        message={t('workflowBuilder.readiness.failed')}
        action={{
          label: t('workflowBuilder.readiness.retry'),
          onClick: () => void readiness.refetch(),
        }}
      />
    );
  }
  if (readiness.isPending) {
    return (
      <BusyRegion label={t('workflowBuilder.readiness.loading')} className="wb-readiness">
        <Skeleton shape="row" />
      </BusyRegion>
    );
  }

  const { ready, faults, warnings } = readiness.data;
  return (
    <section
      id={READINESS_ID}
      tabIndex={-1}
      className="wb-readiness"
      aria-label={t('workflowBuilder.readiness.heading')}
    >
      <p role="status" aria-live="polite" className="visually-hidden">
        {announcement}
      </p>
      {ready ? (
        <p className="wb-readiness__ready">{t('workflowBuilder.readiness.ready')}</p>
      ) : (
        <>
          <p className="wb-readiness__count">
            {t('workflowBuilder.readiness.fix', { count: faults.length })}
          </p>
          <ul className="wb-readiness__faults">
            {faults.map((fault, index) => {
              const step = fault.stepId ? steps.find((entry) => entry.id === fault.stepId) : null;
              const whole = fault.stepOrder === 0;
              const label = whole
                ? t('workflowBuilder.readiness.workflow')
                : t('workflowBuilder.readiness.step', {
                    order: fault.stepOrder,
                    name: step ? stepDisplayName(t, step) : '',
                  }).trim();
              return (
                <li key={`${fault.stepOrder}-${fault.kind}-${index}`}>
                  <span>
                    {label}: {fault.message}
                  </span>
                  {whole ? (
                    <button type="button" onClick={onAddStep}>
                      {t('workflowBuilder.readiness.addStep')}
                    </button>
                  ) : (
                    fault.stepId && (
                      <button type="button" onClick={() => onGoToStep(fault.stepId ?? '')}>
                        {t('workflowBuilder.readiness.goTo')}
                      </button>
                    )
                  )}
                </li>
              );
            })}
          </ul>
        </>
      )}
      {warnings.length > 0 && (
        <>
          <p className="wb-readiness__count">
            {t('workflowBuilder.readiness.warnings', { count: warnings.length })}
          </p>
          <ul className="wb-readiness__faults">
            {warnings.map((warning) => {
              const step = steps.find((entry) => entry.id === warning.stepId);
              return (
                <li key={warning.stepId}>
                  <span>
                    {t('workflowBuilder.readiness.step', {
                      order: warning.stepOrder,
                      name: step ? stepDisplayName(t, step) : '',
                    }).trim()}
                    : {warning.message}
                  </span>
                  <button type="button" onClick={() => onGoToStep(warning.stepId)}>
                    {t('workflowBuilder.readiness.goTo')}
                  </button>
                </li>
              );
            })}
          </ul>
        </>
      )}
    </section>
  );
}
