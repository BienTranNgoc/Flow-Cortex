import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { overLimit } from './textLimit';

interface LimitedFieldProps {
  readonly label: string;
  readonly value: string;
  readonly onChange: (value: string) => void;
  /** The server's refusal of this field; the local counter error wins while the text is too long. */
  readonly error?: string | undefined;
}

/**
 * A single-line text field with a live counter. It has no `maxLength`, so the 201st character can
 * be typed and the counter can say why the action is blocked.
 */
export function LimitedField({ label, value, onChange, error }: Readonly<LimitedFieldProps>) {
  const { t } = useTranslation();
  const id = useId();
  const over = overLimit(value);
  const shown = over ? t('versions.errors.tooLong') : error;
  return (
    <div className="wf-versions__field">
      <label htmlFor={id}>{label}</label>
      <input
        id={id}
        type="text"
        value={value}
        aria-invalid={over || Boolean(error)}
        aria-describedby={`${id}-count`}
        onChange={(event) => onChange(event.target.value)}
      />
      <p id={`${id}-count`} className="wf-versions__counter" aria-live="polite">
        {t('versions.actions.counter', { count: value.length })}
      </p>
      {shown && (
        <p role="alert" className="wf-versions__error">
          {shown}
        </p>
      )}
    </div>
  );
}
