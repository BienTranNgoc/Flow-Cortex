import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { useNavigate } from 'react-router-dom';
import { useFeatures } from '../../app/useFeatures';
import { ConfirmDialog } from '../drive/shared/ConfirmDialog';
import { workflowEditBody } from './builderApi';
import { mapRefusal, type Refusal } from './builderErrors';
import { RefusalLine } from './RefusalLine';
import { useDeleteWorkflow, useRenameWorkflow, type WriteQueue } from './useBuilderWorkflow';

const NAME_MAX = 255;

interface WorkflowSettingsProps {
  readonly workflowId: string;
  readonly name: string;
  /** Called once a rename was saved, with the name it replaced. */
  readonly onRenamed?: (from: string, to: string) => void;
  /** The page's write queue, so a rename waits for the step writes already sent. */
  readonly enqueue?: WriteQueue;
}

/** Rename and delete of the workflow itself, placed in the page heading's actions. */
export function WorkflowSettings({
  workflowId,
  name,
  onRenamed,
  enqueue,
}: Readonly<WorkflowSettingsProps>) {
  const { t } = useTranslation();
  const { trash } = useFeatures();
  const navigate = useNavigate();
  const rename = useRenameWorkflow(workflowId, enqueue);
  const remove = useDeleteWorkflow(workflowId);
  const [renaming, setRenaming] = useState(false);
  const [value, setValue] = useState(name);
  const [clientError, setClientError] = useState<string | null>(null);
  const [refusal, setRefusal] = useState<Refusal | null>(null);
  const [confirming, setConfirming] = useState(false);
  const [deleteRefusal, setDeleteRefusal] = useState<Refusal | null>(null);
  const renameButton = useRef<HTMLButtonElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const errorId = useId();
  const inputId = useId();

  const startRename = () => {
    setValue(name);
    setClientError(null);
    setRefusal(null);
    setRenaming(true);
  };
  const stopRename = () => {
    setRenaming(false);
  };

  // The field and the Rename button each mount on a render of their own, so focus follows it.
  const wasRenaming = useRef(false);
  useEffect(() => {
    if (renaming) {
      inputRef.current?.focus();
      inputRef.current?.select();
    } else if (wasRenaming.current) renameButton.current?.focus();
    wasRenaming.current = renaming;
  }, [renaming]);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (rename.isPending) return;
    const trimmed = value.trim();
    if (!trimmed) {
      setClientError(t('workflowBuilder.settings.required'));
      return;
    }
    if (trimmed.length > NAME_MAX) {
      setClientError(t('workflowBuilder.settings.tooLong'));
      return;
    }
    setClientError(null);
    const body = workflowEditBody({ name }, { name: trimmed });
    if (!body) {
      stopRename();
      return;
    }
    try {
      await rename.mutateAsync(body);
      onRenamed?.(name, trimmed);
      stopRename();
    } catch (error) {
      setRefusal(mapRefusal('renameWorkflow', error));
    }
  };

  const confirmDelete = async () => {
    setDeleteRefusal(null);
    try {
      await remove.mutateAsync();
      setConfirming(false);
      void navigate('/workflows');
    } catch (error) {
      setDeleteRefusal(mapRefusal('deleteWorkflow', error));
    }
  };

  const invalid = Boolean(clientError ?? refusal);
  return (
    <div className="wb-settings">
      {renaming ? (
        <form className="wb-settings__rename" onSubmit={(event) => void submit(event)} noValidate>
          <label htmlFor={inputId} className="visually-hidden">
            {t('workflowBuilder.settings.nameLabel')}
          </label>
          <input
            id={inputId}
            ref={inputRef}
            value={value}
            onChange={(event) => setValue(event.target.value)}
            onKeyDown={(event) => {
              if (event.key === 'Escape') stopRename();
            }}
            aria-invalid={invalid || undefined}
            aria-describedby={invalid ? errorId : undefined}
            autoComplete="off"
          />
          <button
            type="submit"
            disabled={rename.isPending}
            aria-busy={rename.isPending || undefined}
          >
            {rename.isPending
              ? t('workflowBuilder.settings.saving')
              : t('workflowBuilder.settings.save')}
          </button>
          <button type="button" disabled={rename.isPending} onClick={stopRename}>
            {t('workflowBuilder.settings.cancel')}
          </button>
          {clientError ? (
            <p id={errorId} role="alert" className="wb-refusal">
              {clientError}
            </p>
          ) : (
            <RefusalLine refusal={refusal} id={errorId} />
          )}
        </form>
      ) : (
        <>
          <button type="button" ref={renameButton} onClick={startRename}>
            {t('workflowBuilder.settings.rename')}
          </button>
          <button type="button" onClick={() => setConfirming(true)}>
            {t('workflowBuilder.settings.delete')}
          </button>
        </>
      )}
      <ConfirmDialog
        open={confirming}
        title={t('workflowBuilder.settings.deleteTitle')}
        message={t(
          trash
            ? 'workflowBuilder.settings.deleteToTrashMessage'
            : 'workflowBuilder.settings.deleteMessage',
          { name },
        )}
        confirmLabel={t('workflowBuilder.settings.deleteConfirm')}
        busyLabel={t('workflowBuilder.settings.deleting')}
        error={
          deleteRefusal
            ? [t(deleteRefusal.key, deleteRefusal.params), deleteRefusal.serverLine]
                .filter(Boolean)
                .join(' ')
            : null
        }
        busy={remove.isPending}
        onCancel={() => setConfirming(false)}
        onConfirm={() => void confirmDelete()}
      />
    </div>
  );
}
