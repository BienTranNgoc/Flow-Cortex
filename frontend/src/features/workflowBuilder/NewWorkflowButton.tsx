import { Plus } from '@phosphor-icons/react/dist/csr/Plus';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { useNavigate } from 'react-router-dom';
import { useModalDialog } from '../../lib/useModalDialog';
import { mapRefusal, type Refusal } from './builderErrors';
import { RefusalLine } from './RefusalLine';
import { useCreateWorkflow } from './useBuilderWorkflow';
import './WorkflowBuilderPage.css';

/** Opens the dialog that names a new workflow, then lands on its editor. */
export function NewWorkflowButton() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const create = useCreateWorkflow();
  const [open, setOpen] = useState(false);
  const [name, setName] = useState('');
  const [clientError, setClientError] = useState<string | null>(null);
  const [refusal, setRefusal] = useState<Refusal | null>(null);
  const nameRef = useRef<HTMLInputElement>(null);
  const dialogRef = useModalDialog(open, nameRef);
  const titleId = useId();
  const errorId = useId();

  // Runs after the hook has focused the field, so typing replaces the default name.
  useEffect(() => {
    if (open) nameRef.current?.select();
  }, [open]);

  const openDialog = () => {
    setName(t('workflowBuilder.create.defaultName'));
    setClientError(null);
    setRefusal(null);
    setOpen(true);
  };
  const close = () => {
    if (!create.isPending) setOpen(false);
  };

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (create.isPending) return;
    const trimmed = name.trim();
    if (!trimmed) {
      setClientError(t('workflowBuilder.create.required'));
      return;
    }
    setClientError(null);
    setRefusal(null);
    try {
      const created = await create.mutateAsync(trimmed);
      setOpen(false);
      void navigate(`/workflows/${created.id}/edit`);
    } catch (error) {
      setRefusal(mapRefusal('createWorkflow', error));
    }
  };

  const invalid = Boolean(clientError ?? refusal);
  return (
    <>
      <button type="button" className="cortex-btn cortex-btn--primary" onClick={openDialog}>
        <Plus size={16} weight="bold" aria-hidden="true" />
        {t('workflowBuilder.create.button')}
      </button>
      <dialog
        ref={dialogRef}
        className="wb-dialog"
        aria-labelledby={titleId}
        onCancel={(event) => {
          event.preventDefault();
          close();
        }}
        onClose={() => {
          if (open) close();
        }}
      >
        <form onSubmit={(event) => void submit(event)} noValidate>
          <h2 id={titleId} className="wb-dialog__title">
            {t('workflowBuilder.create.title')}
          </h2>
          <div className="field">
            <label htmlFor={`${titleId}-name`}>{t('workflowBuilder.create.nameLabel')}</label>
            <input
              id={`${titleId}-name`}
              ref={nameRef}
              value={name}
              onChange={(event) => setName(event.target.value)}
              aria-invalid={invalid || undefined}
              aria-describedby={invalid ? errorId : undefined}
              autoComplete="off"
            />
            {clientError ? (
              <p id={errorId} role="alert" className="wb-refusal">
                {clientError}
              </p>
            ) : (
              <RefusalLine refusal={refusal} id={errorId} />
            )}
          </div>
          <div className="wb-dialog__actions">
            <button
              type="button"
              className="cortex-btn cortex-btn--secondary"
              disabled={create.isPending}
              onClick={close}
            >
              {t('workflowBuilder.create.cancel')}
            </button>
            <button
              type="submit"
              className="cortex-btn cortex-btn--primary"
              disabled={create.isPending}
              aria-busy={create.isPending || undefined}
            >
              {create.isPending
                ? t('workflowBuilder.create.submitting')
                : t('workflowBuilder.create.submit')}
            </button>
          </div>
        </form>
      </dialog>
    </>
  );
}
