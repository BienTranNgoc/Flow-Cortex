import type { WorkflowInputField } from '@flow-cortex/api-client';
import { useId } from 'react';
import { useTranslation } from 'react-i18next';

const FIELD_REFERENCE = /^\{input:([a-z][a-z0-9_]*)}$/;

interface InputFieldPickerProps {
  readonly fields: readonly WorkflowInputField[] | undefined;
  /** The step's input reference as it is typed now. */
  readonly inputRef: string;
  readonly disabled: boolean;
  readonly onChange: (inputRef: string) => void;
}

/**
 * Makes a step read one answer of the input form, written as `{input:key}`. A file is left out: only the first step
 * receives it. Without a form there is nothing to choose, so nothing is shown.
 */
export function InputFieldPicker({
  fields,
  inputRef,
  disabled,
  onChange,
}: Readonly<InputFieldPickerProps>) {
  const { t } = useTranslation();
  const id = useId();
  const readable = (fields ?? []).filter((field) => field.type !== 'file');
  if (readable.length === 0) return null;
  const key = FIELD_REFERENCE.exec(inputRef.trim())?.[1] ?? '';
  const chosen = readable.some((field) => field.key === key) ? key : '';
  return (
    <>
      <label htmlFor={id}>{t('workflowBuilder.inputForm.readField')}</label>
      <select
        id={id}
        value={chosen}
        disabled={disabled}
        onChange={(event) =>
          onChange(event.target.value === '' ? '' : `{input:${event.target.value}}`)
        }
      >
        <option value="">{t('workflowBuilder.inputForm.readNoField')}</option>
        {readable.map((field) => (
          <option key={field.key} value={field.key}>
            {field.label}
          </option>
        ))}
      </select>
    </>
  );
}
