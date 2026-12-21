import type { TFunction } from 'i18next';
import type { WorkflowEstimate } from '@flow-cortex/api-client';

/**
 * The workflow total as one sentence: the number alone when every step is priced, otherwise a lower bound
 * with the count of steps without a price, never the bare number.
 */
export function totalText(t: TFunction, estimate: WorkflowEstimate): string {
  if (estimate.complete) {
    return t('workflowBuilder.price.total', { count: estimate.totalCredits });
  }
  const unpriced = estimate.steps.filter((line) => line.credits === null).length;
  return t('workflowBuilder.price.partial', { credits: estimate.totalCredits, count: unpriced });
}
