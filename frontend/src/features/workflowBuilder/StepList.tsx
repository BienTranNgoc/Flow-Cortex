import type { Ref } from 'react';
import { useTranslation } from 'react-i18next';
import type { WorkflowStepResponse } from '@flow-cortex/api-client';
import { StatusBlock } from '../../app/StatusBlock';
import { stepDisplayName, stepTypeLabel } from './stepCatalog';
import './WorkflowBuilderPage.css';

interface StepListProps {
  readonly steps: readonly WorkflowStepResponse[];
  readonly selectedId: string | null;
  readonly onSelect: (stepId: string) => void;
  readonly onMove: (index: number, direction: -1 | 1) => void;
  readonly onDelete: (step: WorkflowStepResponse) => void;
  readonly onDuplicate: (step: WorkflowStepResponse) => void;
  readonly onAdd: () => void;
  /** Wraps the empty state so focus can return to its "Add step" button. */
  readonly emptyRef: Ref<HTMLDivElement>;
}

/** The workflow's steps in order, each with its move, edit and delete controls. */
export function StepList({
  steps,
  selectedId,
  onSelect,
  onMove,
  onDelete,
  onDuplicate,
  onAdd,
  emptyRef,
}: Readonly<StepListProps>) {
  const { t } = useTranslation();

  if (steps.length === 0) {
    return (
      <div ref={emptyRef}>
        <StatusBlock
          kind="empty"
          message={t('workflowBuilder.list.empty')}
          action={{ label: t('workflowBuilder.list.addStep'), onClick: onAdd }}
        />
      </div>
    );
  }

  return (
    <ol className="wb-steps">
      {steps.map((step, index) => {
        const display = stepDisplayName(t, step);
        const first = index === 0;
        const last = index === steps.length - 1;
        return (
          <li
            key={step.id}
            className="wb-step"
            aria-current={step.id === selectedId ? 'true' : undefined}
          >
            <span className="wb-step__order">{index + 1}</span>
            <span className="wb-step__name">{display}</span>
            <span className="wb-step__type">{stepTypeLabel(t, step.type ?? '')}</span>
            {step.mode === 'remote' && (
              <span className="wb-step__remote">{t('workflowBuilder.list.remote')}</span>
            )}
            <span className="wb-step__actions">
              {/* aria-disabled keeps focus on a button that has just reached an end of the list. */}
              <button
                type="button"
                aria-label={t('workflowBuilder.list.moveUp', { name: display })}
                aria-disabled={first || undefined}
                onClick={() => {
                  if (!first) onMove(index, -1);
                }}
              >
                <span aria-hidden="true">↑</span>
              </button>
              <button
                type="button"
                aria-label={t('workflowBuilder.list.moveDown', { name: display })}
                aria-disabled={last || undefined}
                onClick={() => {
                  if (!last) onMove(index, 1);
                }}
              >
                <span aria-hidden="true">↓</span>
              </button>
              <button
                type="button"
                data-edit-for={step.id}
                aria-label={t('workflowBuilder.list.edit', { name: display })}
                onClick={() => step.id && onSelect(step.id)}
              >
                {t('workflowBuilder.list.editShort')}
              </button>
              <button
                type="button"
                aria-label={t('workflowBuilder.list.duplicate', { name: display })}
                onClick={() => onDuplicate(step)}
              >
                {t('workflowBuilder.list.duplicateShort')}
              </button>
              <button
                type="button"
                aria-label={t('workflowBuilder.list.delete', { name: display })}
                onClick={() => onDelete(step)}
              >
                <span aria-hidden="true">×</span>
              </button>
            </span>
          </li>
        );
      })}
    </ol>
  );
}
