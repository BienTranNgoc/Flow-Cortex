import { useId, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import {
  FIELD_TYPES,
  optionsOf,
  usesLength,
  type FieldDraft,
  type FieldType,
} from './inputFormDraft';

type TextName = Exclude<keyof FieldDraft, 'row' | 'keyTyped' | 'type' | 'required'>;

interface ControlProps {
  id: string;
  disabled: boolean;
  'aria-invalid': true | undefined;
  'aria-describedby': string | undefined;
}

interface Editing {
  readonly draft: FieldDraft;
  /** Starts every control's id. */
  readonly id: string;
  readonly disabled: boolean;
  readonly reasonOf: (name: string) => string | undefined;
  readonly onChange: (patch: Partial<FieldDraft>) => void;
}

/** One labelled control with its hint and the reason the server gave for it. */
function Row({
  editing,
  name,
  hint,
  children,
}: Readonly<{
  editing: Editing;
  name: TextName | 'type';
  hint?: string | undefined;
  children: (control: ControlProps) => ReactNode;
}>) {
  const { t } = useTranslation();
  const id = `${editing.id}-${name}`;
  const reason = editing.reasonOf(name);
  const describedBy = [hint ? `${id}-hint` : '', reason ? `${id}-error` : '']
    .filter(Boolean)
    .join(' ');
  return (
    <div className="field">
      <label htmlFor={id}>{t(`workflowBuilder.inputForm.${name}`)}</label>
      {children({
        id,
        disabled: editing.disabled,
        'aria-invalid': reason ? true : undefined,
        'aria-describedby': describedBy || undefined,
      })}
      {hint && (
        <p id={`${id}-hint`} className="wb-input-form__hint">
          {hint}
        </p>
      )}
      {reason && (
        <p id={`${id}-error`} role="alert" className="wb-refusal">
          {reason}
        </p>
      )}
    </div>
  );
}

/** A row whose control is one text; `rows` makes it a text area. */
function TextRow({
  editing,
  name,
  type = 'text',
  rows,
  decimal = false,
}: Readonly<{
  editing: Editing;
  name: TextName;
  type?: 'text' | 'date';
  rows?: number;
  decimal?: boolean;
}>) {
  const change = (value: string) => editing.onChange({ [name]: value });
  return (
    <Row editing={editing} name={name}>
      {(control) =>
        rows ? (
          <textarea
            {...control}
            rows={rows}
            value={editing.draft[name]}
            onChange={(event) => change(event.target.value)}
          />
        ) : (
          <input
            {...control}
            type={type}
            inputMode={decimal ? 'decimal' : undefined}
            autoComplete="off"
            value={editing.draft[name]}
            onChange={(event) => change(event.target.value)}
          />
        )
      }
    </Row>
  );
}

function DefaultRow({ editing }: Readonly<{ editing: Editing }>) {
  const { t } = useTranslation();
  const { draft } = editing;
  if (draft.type !== 'yes_no' && draft.type !== 'choice') {
    return (
      <TextRow
        editing={editing}
        name="defaultValue"
        type={draft.type === 'date' ? 'date' : 'text'}
        {...(draft.type === 'long_text' ? { rows: 2 } : {})}
      />
    );
  }
  const options =
    draft.type === 'yes_no'
      ? [
          { value: 'yes', label: t('workflow.form.yes') },
          { value: 'no', label: t('workflow.form.no') },
        ]
      : [...new Set(optionsOf(draft))].map((option) => ({ value: option, label: option }));
  return (
    <Row editing={editing} name="defaultValue">
      {(control) => (
        <select
          {...control}
          value={draft.defaultValue}
          onChange={(event) => editing.onChange({ defaultValue: event.target.value })}
        >
          <option value="">{t('workflowBuilder.inputForm.noDefault')}</option>
          {options.map((option) => (
            <option key={option.value} value={option.value}>
              {option.label}
            </option>
          ))}
        </select>
      )}
    </Row>
  );
}

interface InputFieldEditorProps {
  readonly draft: FieldDraft;
  /** One-based place in the form. */
  readonly position: number;
  readonly total: number;
  /** Reasons by path, `fields[0].key` being the key of the first field. */
  readonly errors: Readonly<Record<string, string>>;
  readonly disabled: boolean;
  readonly onChange: (patch: Partial<FieldDraft>) => void;
  readonly onMove: (direction: -1 | 1) => void;
  readonly onRemove: () => void;
}

/** One field of the input form being edited; it shows only the limits its kind of answer uses. */
export function InputFieldEditor({
  draft,
  position,
  total,
  errors,
  disabled,
  onChange,
  onMove,
  onRemove,
}: Readonly<InputFieldEditorProps>) {
  const { t } = useTranslation();
  const editing: Editing = {
    draft,
    id: useId(),
    disabled,
    reasonOf: (name) => errors[`fields[${position - 1}].${name}`],
    onChange,
  };
  const keyHint =
    draft.key && draft.type !== 'file'
      ? t('workflowBuilder.inputForm.keyHint', { reference: `{input:${draft.key}}` })
      : undefined;

  return (
    <fieldset className="wb-input-form__field">
      <legend>{t('workflowBuilder.inputForm.fieldLegend', { position })}</legend>
      <div className="wb-palette__fields">
        <Row editing={editing} name="label">
          {(control) => (
            <input
              {...control}
              data-field-label
              type="text"
              required
              autoComplete="off"
              value={draft.label}
              onChange={(event) => onChange({ label: event.target.value })}
            />
          )}
        </Row>
        <Row editing={editing} name="type">
          {(control) => (
            <select
              {...control}
              value={draft.type}
              onChange={(event) =>
                onChange({ type: event.target.value as FieldType, defaultValue: '' })
              }
            >
              {FIELD_TYPES.map((type) => (
                <option key={type} value={type}>
                  {t(`workflowBuilder.inputForm.types.${type}`)}
                </option>
              ))}
            </select>
          )}
        </Row>
        <Row editing={editing} name="key" hint={keyHint}>
          {(control) => (
            <input
              {...control}
              value={draft.key}
              onChange={(event) => onChange({ key: event.target.value, keyTyped: true })}
              type="text"
              required
              autoComplete="off"
              autoCapitalize="none"
              spellCheck={false}
            />
          )}
        </Row>
        <TextRow editing={editing} name="help" />
        {draft.type === 'choice' && <TextRow editing={editing} name="options" rows={3} />}
        {usesLength(draft.type) && <TextRow editing={editing} name="maxLength" decimal />}
        {draft.type === 'number' && <TextRow editing={editing} name="min" decimal />}
        {draft.type === 'number' && <TextRow editing={editing} name="max" decimal />}
        {draft.type !== 'file' && <DefaultRow editing={editing} />}
      </div>
      <label className="wb-input-form__check">
        <input
          type="checkbox"
          checked={draft.required}
          disabled={disabled}
          onChange={(event) => onChange({ required: event.target.checked })}
        />
        {t('workflowBuilder.inputForm.required')}
      </label>
      <div className="wb-input-form__actions">
        <button
          type="button"
          disabled={disabled || position === 1}
          aria-label={t('workflowBuilder.inputForm.moveUp', { position })}
          onClick={() => onMove(-1)}
        >
          ↑
        </button>
        <button
          type="button"
          disabled={disabled || position === total}
          aria-label={t('workflowBuilder.inputForm.moveDown', { position })}
          onClick={() => onMove(1)}
        >
          ↓
        </button>
        <button
          type="button"
          disabled={disabled}
          aria-label={t('workflowBuilder.inputForm.removeField', { position })}
          onClick={onRemove}
        >
          {t('workflowBuilder.inputForm.remove')}
        </button>
      </div>
    </fieldset>
  );
}
