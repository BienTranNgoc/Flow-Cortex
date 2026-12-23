import type { DataEntryResponse } from '@flow-cortex/api-client';
import { useId, useRef, useState, type FormEvent, type RefObject } from 'react';
import { useTranslation } from 'react-i18next';
import { StatusBlock } from '../../../app/StatusBlock';
import { activeLocale } from '../../../lib/i18n';
import { problemDetailOf } from '../../../lib/problemMessage';
import { ModalShell } from '../../assets/components/ModalShell';
import '../../assets/assets.css';
import { formatBytes } from '../../drive/model/formatBytes';
import { ENTRY_TYPES, TEXT_TYPE, isValidKey, toEntryText, toValueText } from './entryValue';
import { isConflict, readEntry, useEntry, useSaveEntry } from './useDataStore';
import './dataStore.css';

interface DataEntryDialogProps {
  readonly open: boolean;
  readonly workflowId: string;
  /** The entry to edit, or null to add one. */
  readonly entryKey: string | null;
  readonly maxValueBytes: number;
  readonly onSaved: () => void;
  readonly onClose: () => void;
}

/** Adds or edits one data-store entry. */
export function DataEntryDialog({
  open,
  workflowId,
  entryKey,
  maxValueBytes,
  onSaved,
  onClose,
}: Readonly<DataEntryDialogProps>) {
  const { t } = useTranslation();
  const bodyRef = useRef<HTMLDivElement>(null);
  const [busy, setBusy] = useState(false);
  const form = { workflowId, maxValueBytes, onSaved, onClose, onBusy: setBusy };
  return (
    <ModalShell
      open={open}
      title={
        entryKey === null
          ? t('dataStore.form.addTitle')
          : t('dataStore.form.editTitle', { key: entryKey })
      }
      initialFocus={bodyRef}
      busy={busy}
      onCancel={onClose}
    >
      <div ref={bodyRef} tabIndex={-1} className="data-entry">
        {entryKey === null ? (
          <EntryForm {...form} stored={null} />
        ) : (
          <LoadedForm {...form} entryKey={entryKey} />
        )}
      </div>
    </ModalShell>
  );
}

interface FormProps {
  readonly workflowId: string;
  readonly maxValueBytes: number;
  readonly onSaved: () => void;
  readonly onClose: () => void;
  readonly onBusy: (busy: boolean) => void;
}

function LoadedForm({ entryKey, ...form }: Readonly<FormProps & { entryKey: string }>) {
  const { t } = useTranslation();
  const entry = useEntry(form.workflowId, entryKey);
  if (entry.data) return <EntryForm {...form} stored={entry.data} />;
  return (
    <>
      {entry.isPending ? (
        <p role="status">{t('dataStore.form.loading')}</p>
      ) : (
        <StatusBlock
          kind="error"
          message={problemDetailOf(entry.error) ?? t('dataStore.form.loadError')}
          action={{ label: t('common.state.retry'), onClick: () => void entry.refetch() }}
        />
      )}
      <div className="assets-dialog__actions">
        <button type="button" onClick={form.onClose}>
          {t('dataStore.form.cancel')}
        </button>
      </div>
    </>
  );
}

function startOf(stored: DataEntryResponse | null) {
  return {
    key: stored?.key ?? '',
    type: stored?.dataType ?? TEXT_TYPE,
    readable: stored?.readableByRunners ?? false,
    ...(stored ? toEntryText(stored) : { text: '', raw: true }),
  };
}

function EntryForm({
  workflowId,
  maxValueBytes,
  stored,
  onSaved,
  onClose,
  onBusy,
}: Readonly<FormProps & { stored: DataEntryResponse | null }>) {
  const { t } = useTranslation();
  const ids = useId();
  const keyRef = useRef<HTMLInputElement>(null);
  const valueRef = useRef<HTMLTextAreaElement>(null);
  const save = useSaveEntry(workflowId);
  // The version the member is editing; a save is refused when the server holds another one.
  const [seen, setSeen] = useState(stored);
  const [form, setForm] = useState(() => startOf(stored));
  const [fault, setFault] = useState<'key' | 'value' | null>(null);
  const [reload, setReload] = useState<'idle' | 'busy' | 'failed'>('idle');
  const types = ENTRY_TYPES.some((type) => type === form.type)
    ? ENTRY_TYPES
    : [...ENTRY_TYPES, form.type];
  const conflict = save.isError && isConflict(save.error);
  const change = (next: Partial<typeof form>) => {
    setFault(null);
    setForm((current) => ({ ...current, ...next }));
  };

  const fail = (field: 'key' | 'value', ref: RefObject<HTMLElement>) => {
    setFault(field);
    ref.current?.focus();
  };

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (save.isPending) return;
    if (!isValidKey(form.key)) return fail('key', keyRef);
    const valueText = toValueText(form);
    if (valueText === null) return fail('value', valueRef);
    onBusy(true);
    save.mutate(
      {
        key: form.key,
        body: {
          valueText,
          dataType: form.type,
          readableByRunners: form.readable,
          expectedUpdatedAt: seen?.updatedAt ?? null,
        },
      },
      { onSuccess: onSaved, onSettled: () => onBusy(false) },
    );
  };

  const loadCurrent = async () => {
    setReload('busy');
    try {
      const current = await readEntry(workflowId, form.key);
      setSeen(current);
      setForm(startOf(current));
      setFault(null);
      save.reset();
      setReload('idle');
      valueRef.current?.focus();
    } catch {
      setReload('failed');
    }
  };

  return (
    <form className="data-entry" noValidate onSubmit={submit}>
      <div className="data-entry__field">
        <label htmlFor={`${ids}-key`}>{t('dataStore.form.key')}</label>
        <input
          id={`${ids}-key`}
          ref={keyRef}
          value={form.key}
          readOnly={seen !== null}
          maxLength={100}
          autoComplete="off"
          spellCheck={false}
          aria-invalid={fault === 'key' || undefined}
          aria-describedby={`${ids}-key-hint`}
          onChange={(event) => change({ key: event.target.value })}
        />
        <p
          id={`${ids}-key-hint`}
          className={fault === 'key' ? 'data-entry__error' : 'data-store__hint'}
          role={fault === 'key' ? 'alert' : undefined}
        >
          {t(seen ? 'dataStore.form.keyFixed' : 'dataStore.form.keyHint')}
        </p>
      </div>
      <div className="data-entry__field">
        <label htmlFor={`${ids}-type`}>{t('dataStore.form.type')}</label>
        <select
          id={`${ids}-type`}
          value={form.type}
          onChange={(event) =>
            change({ type: event.target.value, raw: event.target.value === TEXT_TYPE })
          }
        >
          {types.map((type) => (
            <option key={type} value={type}>
              {t(`dataStore.types.${type}`, { defaultValue: type })}
            </option>
          ))}
        </select>
      </div>
      <div className="data-entry__field">
        <label htmlFor={`${ids}-value`}>{t('dataStore.form.value')}</label>
        <textarea
          id={`${ids}-value`}
          ref={valueRef}
          rows={8}
          value={form.text}
          spellCheck={form.raw}
          aria-invalid={fault === 'value' || undefined}
          aria-describedby={`${ids}-value-hint`}
          onChange={(event) => change({ text: event.target.value })}
        />
        <p
          id={`${ids}-value-hint`}
          className={fault === 'value' ? 'data-entry__error' : 'data-store__hint'}
          role={fault === 'value' ? 'alert' : undefined}
        >
          {fault === 'value'
            ? t('dataStore.form.valueInvalid')
            : t(form.raw ? 'dataStore.form.textHint' : 'dataStore.form.jsonHint', {
                size: formatBytes(maxValueBytes, activeLocale()),
              })}
        </p>
      </div>
      <div className="data-entry__field">
        <label className="data-entry__switch">
          <input
            type="checkbox"
            role="switch"
            checked={form.readable}
            aria-describedby={`${ids}-readable-hint`}
            onChange={(event) => change({ readable: event.target.checked })}
          />
          <span>{t('dataStore.form.readable')}</span>
        </label>
        <p id={`${ids}-readable-hint`} className="data-store__hint">
          {t('dataStore.form.readableHint')}
        </p>
      </div>
      {save.isError && (
        <div role="alert" className="data-entry__error">
          <p>{problemDetailOf(save.error) ?? t('dataStore.form.failed')}</p>
          {conflict && seen && <p>{t('dataStore.form.conflictHint')}</p>}
        </div>
      )}
      {conflict && seen && (
        <button type="button" disabled={reload === 'busy'} onClick={() => void loadCurrent()}>
          {t(reload === 'busy' ? 'dataStore.form.loading' : 'dataStore.form.loadCurrent')}
        </button>
      )}
      {reload === 'failed' && (
        <p role="alert" className="data-entry__error">
          {t('dataStore.form.currentFailed')}
        </p>
      )}
      <div className="assets-dialog__actions">
        <button type="button" disabled={save.isPending} onClick={onClose}>
          {t('dataStore.form.cancel')}
        </button>
        <button
          type="submit"
          className="assets-button assets-button--primary"
          disabled={save.isPending}
          aria-busy={save.isPending}
        >
          {t(save.isPending ? 'dataStore.form.saving' : 'dataStore.form.save')}
        </button>
      </div>
    </form>
  );
}
