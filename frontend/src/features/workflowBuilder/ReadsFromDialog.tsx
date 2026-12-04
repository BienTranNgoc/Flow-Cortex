import { useId, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { useModalDialog } from '../../lib/useModalDialog';
import './WorkflowBuilderPage.css';

export interface ReadsFromOption {
  readonly id: string;
  readonly order: number;
  readonly name: string;
  /** The step already reads this one. */
  readonly current: boolean;
}

interface ReadsFromDialogProps {
  readonly open: boolean;
  /** One-based order of the step that will read the choice. */
  readonly order: number;
  /** The steps before it: a step can only read an earlier one. */
  readonly options: readonly ReadsFromOption[];
  readonly onChoose: (stepId: string) => void;
  readonly onClose: () => void;
}

/** Picks which earlier step a step reads, for the canvas key C and the step panel button. */
export function ReadsFromDialog({
  open,
  order,
  options,
  onChoose,
  onClose,
}: Readonly<ReadsFromDialogProps>) {
  const { t } = useTranslation();
  const titleId = useId();
  const cancelRef = useRef<HTMLButtonElement>(null);
  const firstRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(open, options.length > 0 ? firstRef : cancelRef);

  return (
    <dialog
      ref={dialogRef}
      className="wb-dialog"
      aria-labelledby={titleId}
      onCancel={(event) => {
        event.preventDefault();
        onClose();
      }}
      onClose={() => {
        if (open) onClose();
      }}
    >
      <h2 id={titleId} className="wb-dialog__title">
        {t('workflowBuilder.readsFrom.title')}
      </h2>
      {options.length === 0 ? (
        <p>{t('workflowBuilder.readsFrom.none')}</p>
      ) : (
        <>
          <p>{t('workflowBuilder.readsFrom.intro', { order })}</p>
          <ul className="wb-readers__list">
            {options.map((option, index) => (
              <li key={option.id} className="wb-readers__row">
                <button
                  ref={index === 0 ? firstRef : undefined}
                  type="button"
                  onClick={() => onChoose(option.id)}
                >
                  {t('workflowBuilder.readsFrom.row', { order: option.order, name: option.name })}
                </button>
                {option.current && <span>{t('workflowBuilder.readsFrom.current')}</span>}
              </li>
            ))}
          </ul>
        </>
      )}
      <div className="wb-dialog__actions">
        <button ref={cancelRef} type="button" onClick={onClose}>
          {t('workflowBuilder.readsFrom.cancel')}
        </button>
      </div>
    </dialog>
  );
}
