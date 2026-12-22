import type { WorkflowInputField } from '@flow-cortex/api-client';
import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { useModalDialog } from '../../lib/useModalDialog';
import { builderSetInputForm } from './builderApi';
import { mapRefusal } from './builderErrors';
import { invalidateWorkflow } from './builderKeys';
import {
  draftsOf,
  fieldsOf,
  formErrors,
  keyFromLabel,
  MAX_FIELDS,
  newDraft,
  numberFaults,
  type FieldDraft,
} from './inputFormDraft';
import { InputFieldEditor } from './InputFieldEditor';
import type { WriteQueue } from './useBuilderWorkflow';
import './InputFormDialog.css';
import './WorkflowBuilderPage.css';

interface InputFormDialogProps {
  readonly workflowId: string;
  /** The stored fields; empty while the workflow starts from one text. */
  readonly fields: readonly WorkflowInputField[];
  /** The page's serial write queue, so the form is saved behind the step writes already sent. */
  readonly enqueue: WriteQueue;
}

/** "Input form": the fields a member fills in to start this workflow. Saving no field removes the form. */
export function InputFormDialog({ workflowId, fields, enqueue }: Readonly<InputFormDialogProps>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const titleId = useId();
  const [open, setOpen] = useState(false);
  const [drafts, setDrafts] = useState<readonly FieldDraft[]>([]);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [failure, setFailure] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [announcement, setAnnouncement] = useState('');
  /** The row whose name takes focus once it is on the page. */
  const [focusRow, setFocusRow] = useState<number | null>(null);
  const nextRow = useRef(0);
  const sending = useRef(false);
  const addRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(open, addRef);

  useEffect(() => {
    if (focusRow === null) return;
    dialogRef.current
      ?.querySelector<HTMLElement>(`[data-row="${focusRow}"] [data-field-label]`)
      ?.focus();
    setFocusRow(null);
  }, [focusRow, dialogRef]);

  const start = () => {
    const stored = draftsOf(fields);
    nextRow.current = stored.length;
    setDrafts(stored);
    setErrors({});
    setFailure(null);
    setAnnouncement('');
    setOpen(true);
  };
  const close = () => {
    if (!busy) setOpen(false);
  };

  // An error names a position, so any change of the list or of a field drops the ones it may no longer match.
  const replace = (next: readonly FieldDraft[]) => {
    setDrafts(next);
    setErrors({});
  };

  const change = (index: number, patch: Partial<FieldDraft>) => {
    const taken = drafts.filter((_, other) => other !== index).map((draft) => draft.key);
    setDrafts(
      drafts.map((draft, position) => {
        if (position !== index) return draft;
        const next = { ...draft, ...patch };
        return next.keyTyped || patch.label === undefined
          ? next
          : { ...next, key: keyFromLabel(next.label, taken) };
      }),
    );
    setErrors((shown) =>
      Object.fromEntries(
        Object.entries(shown).filter(([path]) => !path.startsWith(`fields[${index}].`)),
      ),
    );
  };

  const add = () => {
    const row = nextRow.current;
    nextRow.current += 1;
    replace([...drafts, newDraft(row)]);
    setFocusRow(row);
  };

  const remove = (index: number) => {
    replace(drafts.filter((_, position) => position !== index));
    setAnnouncement(t('workflowBuilder.inputForm.removed'));
    addRef.current?.focus();
  };

  const move = (index: number, direction: -1 | 1) => {
    const next = [...drafts];
    const [moved] = next.splice(index, 1);
    if (!moved) return;
    next.splice(index + direction, 0, moved);
    replace(next);
    setAnnouncement(
      t('workflowBuilder.inputForm.moved', {
        position: index + direction + 1,
        total: drafts.length,
      }),
    );
  };

  const showErrors = (refused: Record<string, string>) => {
    setErrors(refused);
    const index = /^fields\[(\d+)]/.exec(Object.keys(refused)[0] ?? '')?.[1];
    const row = index === undefined ? undefined : drafts[Number(index)]?.row;
    if (row !== undefined) setFocusRow(row);
  };

  const save = async (event: FormEvent) => {
    event.preventDefault();
    if (sending.current) return;
    setFailure(null);
    const faults = numberFaults(drafts);
    if (faults.length > 0) {
      showErrors(
        Object.fromEntries(faults.map((path) => [path, t('workflowBuilder.inputForm.notANumber')])),
      );
      return;
    }
    sending.current = true;
    setBusy(true);
    try {
      await enqueue(() => builderSetInputForm(workflowId, fieldsOf(drafts)));
      await invalidateWorkflow(queryClient, workflowId);
      setOpen(false);
    } catch (error) {
      const refused = formErrors(error);
      if (Object.keys(refused).length > 0) showErrors(refused);
      else {
        const refusal = mapRefusal('editForm', error);
        setFailure([t(refusal.key, refusal.params), refusal.serverLine].filter(Boolean).join(' '));
      }
    } finally {
      sending.current = false;
      setBusy(false);
    }
  };

  return (
    <div className="wb-publish">
      <button type="button" onClick={start}>
        {fields.length > 0
          ? t('workflowBuilder.inputForm.openCount', { count: fields.length })
          : t('workflowBuilder.inputForm.open')}
      </button>
      <dialog
        ref={dialogRef}
        className="wb-dialog wb-dialog--wide"
        aria-labelledby={titleId}
        onCancel={(event) => {
          event.preventDefault();
          close();
        }}
        onClose={() => {
          if (open) close();
        }}
      >
        <h2 id={titleId} className="wb-dialog__title">
          {t('workflowBuilder.inputForm.title')}
        </h2>
        <p>{t('workflowBuilder.inputForm.intro')}</p>
        <form onSubmit={(event) => void save(event)} noValidate>
          {drafts.length === 0 ? (
            <p>{t('workflowBuilder.inputForm.empty')}</p>
          ) : (
            <ol className="wb-input-form">
              {drafts.map((draft, index) => (
                <li key={draft.row} data-row={draft.row}>
                  <InputFieldEditor
                    draft={draft}
                    position={index + 1}
                    total={drafts.length}
                    errors={errors}
                    disabled={busy}
                    onChange={(patch) => change(index, patch)}
                    onMove={(direction) => move(index, direction)}
                    onRemove={() => remove(index)}
                  />
                </li>
              ))}
            </ol>
          )}
          <button
            type="button"
            ref={addRef}
            disabled={busy || drafts.length >= MAX_FIELDS}
            onClick={add}
          >
            {t('workflowBuilder.inputForm.add')}
          </button>
          {(failure ?? errors['fields']) && (
            <p role="alert" className="wb-refusal">
              {failure ?? errors['fields']}
            </p>
          )}
          <p role="status" aria-live="polite" className="visually-hidden">
            {announcement}
          </p>
          <div className="wb-dialog__actions">
            <button type="button" disabled={busy} onClick={close}>
              {t('workflowBuilder.inputForm.cancel')}
            </button>
            <button type="submit" aria-disabled={busy || undefined}>
              {t(busy ? 'workflowBuilder.inputForm.saving' : 'workflowBuilder.inputForm.save')}
            </button>
          </div>
        </form>
      </dialog>
    </div>
  );
}
