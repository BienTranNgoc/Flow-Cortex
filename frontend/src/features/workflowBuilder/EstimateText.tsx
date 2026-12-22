import { useTranslation } from 'react-i18next';
import { totalText } from './estimateTotalText';
import { useWorkflowEstimate } from './useWorkflowEstimate';
import './WorkflowBuilderPage.css';

/** The one type whose real charge follows the tokens a run uses, so its number is an estimate only. */
const TOKEN_PRICED_TYPE = 'llm.text';

interface StepPriceLineProps {
  readonly workflowId: string;
  readonly stepId: string;
  readonly type: string;
}

/**
 * What one run of a step costs, from the server's estimate: a number, "no estimate yet", or a dash when
 * the read failed. Nothing while credits are off; an empty line of the same height while the read is pending.
 */
export function StepPriceLine({ workflowId, stepId, type }: Readonly<StepPriceLineProps>) {
  const { t } = useTranslation();
  const read = useWorkflowEstimate(workflowId);
  if (read.kind === 'off') return null;
  if (read.kind === 'error') {
    return <p className="wb-price">{t('workflowBuilder.price.failed')}</p>;
  }
  const line = read.kind === 'ready' ? read.estimate.steps.find((l) => l.stepId === stepId) : undefined;
  if (!line) return <p className="wb-price" aria-hidden="true" />;
  if (line.credits === null) {
    return <p className="wb-price">{t('workflowBuilder.price.none')}</p>;
  }
  return (
    <p className="wb-price">
      <span>{t('workflowBuilder.price.step', { count: line.credits })}</span>
      {type === TOKEN_PRICED_TYPE && (
        <span className="wb-price__note"> {t('workflowBuilder.price.tokenNote')}</span>
      )}
    </p>
  );
}

/**
 * The per-run total beside the readiness block. A polite live region, so a changed number is announced;
 * hidden for a workflow with no steps, while credits are off and when the read failed.
 */
export function WorkflowTotal({ workflowId }: Readonly<{ workflowId: string }>) {
  const { t } = useTranslation();
  const read = useWorkflowEstimate(workflowId);
  if (read.kind === 'off' || read.kind === 'error') return null;
  if (read.kind === 'ready' && read.estimate.steps.length === 0) return null;
  return (
    <p className="wb-total" aria-live="polite" aria-atomic="true">
      {read.kind === 'ready' ? totalText(t, read.estimate) : ''}
    </p>
  );
}
