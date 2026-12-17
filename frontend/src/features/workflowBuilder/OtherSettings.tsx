import { useTranslation } from 'react-i18next';
import { faultText } from './paramLabels';

interface OtherSettingsProps {
  /** The stored top-level keys the schema does not declare, with their values. */
  readonly entries: readonly (readonly [string, unknown])[];
  /** A closed schema refuses these keys on save, so each one carries the not-accepted message. */
  readonly closed: boolean;
  readonly onRemove: (key: string) => void;
  readonly readOnly?: boolean | undefined;
}

const valueText = (value: unknown) =>
  typeof value === 'string' ? value : (JSON.stringify(value) ?? String(value));

/** Stored keys the step type no longer declares: kept on save until the member removes them. */
export function OtherSettings({
  entries,
  closed,
  onRemove,
  readOnly,
}: Readonly<OtherSettingsProps>) {
  const { t } = useTranslation();
  if (entries.length === 0) return null;
  return (
    <fieldset className="wb-params__group wb-params__other">
      <legend>{t('workflowBuilder.form.otherSettings')}</legend>
      <ul className="wb-params__other-list">
        {entries.map(([key, value]) => (
          <li key={key} className="wb-params__other-row">
            <code>{key}</code>
            <span className="wb-params__other-value">{valueText(value)}</span>
            <button
              type="button"
              disabled={readOnly}
              aria-label={t('workflowBuilder.form.removeSetting', { key })}
              onClick={() => onRemove(key)}
            >
              {t('workflowBuilder.form.remove')}
            </button>
            {closed && (
              <p className="wb-refusal">{faultText(t, key, { code: 'UNKNOWN_KEY', params: {} })}</p>
            )}
          </li>
        ))}
      </ul>
    </fieldset>
  );
}
