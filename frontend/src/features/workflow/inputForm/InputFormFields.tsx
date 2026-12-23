import type { WorkflowInputField } from '@flow-cortex/api-client';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import type { Answers } from './inputForm';
import './inputForm.css';

const INPUT_TYPES: Partial<Record<WorkflowInputField['type'], string>> = {
  date: 'date',
  link: 'url',
};

interface InputFormFieldsProps {
  readonly fields: readonly WorkflowInputField[];
  /** Starts every control's id, so two forms on one page never share one. */
  readonly idPrefix: string;
  readonly answers: Answers;
  readonly errors: Readonly<Record<string, string>>;
  readonly readOnly?: boolean;
  readonly onChange: (key: string, answer: string) => void;
  /** Extensions a file field offers; without it file fields are left out. */
  readonly accept?: string;
  readonly onPick?: (key: string, file: File | undefined) => void;
}

/** The fields of a workflow's input form in order, each with its guidance and the reason it was refused. */
export function InputFormFields({
  fields,
  idPrefix,
  answers,
  errors,
  readOnly = false,
  onChange,
  accept,
  onPick,
}: Readonly<InputFormFieldsProps>) {
  const { t } = useTranslation();

  const control = (field: WorkflowInputField, id: string, describedBy: string | undefined) => {
    const shared = {
      id,
      required: field.required,
      'aria-invalid': errors[field.key] ? true : undefined,
      'aria-describedby': describedBy,
    };
    const written = {
      ...shared,
      value: answers[field.key] ?? '',
      onChange: (event: { target: { value: string } }) => onChange(field.key, event.target.value),
    };
    const choices = (options: ReactNode) => (
      <select {...written} disabled={readOnly}>
        <option value="">{t('workflow.form.notChosen')}</option>
        {options}
      </select>
    );
    switch (field.type) {
      case 'long_text':
        return <textarea {...written} rows={4} readOnly={readOnly} />;
      case 'yes_no':
        return choices(
          <>
            <option value="yes">{t('workflow.form.yes')}</option>
            <option value="no">{t('workflow.form.no')}</option>
          </>,
        );
      case 'choice':
        return choices(
          field.options?.map((option) => (
            <option key={option} value={option}>
              {option}
            </option>
          )),
        );
      case 'file':
        return (
          <input
            {...shared}
            type="file"
            accept={accept}
            disabled={readOnly}
            onChange={(event) => onPick?.(field.key, event.target.files?.[0])}
          />
        );
      default:
        return (
          <input
            {...written}
            type={INPUT_TYPES[field.type] ?? 'text'}
            inputMode={field.type === 'number' ? 'decimal' : undefined}
            readOnly={readOnly}
            autoComplete="off"
          />
        );
    }
  };

  return (
    <div className="input-form">
      {fields
        .filter((field) => field.type !== 'file' || onPick !== undefined)
        .map((field) => {
          const id = `${idPrefix}-${field.key}`;
          const error = errors[field.key];
          const describedBy =
            [field.help ? `${id}-help` : '', error ? `${id}-error` : ''].filter(Boolean).join(' ') ||
            undefined;
          return (
            <div key={field.key} className="field">
              <label htmlFor={id}>
                {field.label}
                {!field.required && (
                  <span className="input-form__optional"> {t('workflow.form.optional')}</span>
                )}
              </label>
              {control(field, id, describedBy)}
              {field.help && (
                <p id={`${id}-help`} className="field-hint">
                  {field.help}
                </p>
              )}
              {error && (
                <p id={`${id}-error`} className="field-error" role="alert">
                  {error}
                </p>
              )}
            </div>
          );
        })}
    </div>
  );
}
