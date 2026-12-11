import { X } from '@phosphor-icons/react';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { FIELD_LIST_MAX, FIELD_TEXT_MAX } from '../entitiesApi';
import { KIND_FIELD_KEYS, LIST_FIELD_KEYS, type EntityKind } from '../entityRules';

const MULTILINE_FIELDS: ReadonlySet<string> = new Set(['companyBio', 'description', 'highlights']);

interface EntityKindFieldsProps {
  readonly kind: EntityKind;
  readonly fields: Readonly<Record<string, string | string[]>>;
  readonly onChange?: ((key: string, value: string | string[]) => void) | undefined;
  readonly errors?: Readonly<Record<string, string>> | undefined;
  readonly readOnly?: boolean | undefined;
}

interface ListFieldEditorProps {
  readonly fieldKey: string;
  readonly label: string;
  readonly placeholder: string;
  readonly hint: string;
  readonly items: readonly string[];
  readonly isColor: boolean;
  readonly error?: string | undefined;
  readonly onChange: (next: string[]) => void;
}

function ListFieldEditor({
  fieldKey,
  label,
  placeholder,
  hint,
  items,
  isColor,
  error,
  onChange,
}: Readonly<ListFieldEditorProps>) {
  const { t } = useTranslation();
  const inputId = useId();
  const hintId = useId();
  const errorId = useId();
  const [draft, setDraft] = useState('');

  const atCap = items.length >= FIELD_LIST_MAX;

  function addEntry() {
    const trimmed = draft.trim();
    if (trimmed === '' || atCap) return;
    onChange([...items, trimmed]);
    setDraft('');
  }

  function removeEntry(index: number) {
    onChange(items.filter((_, idx) => idx !== index));
  }

  return (
    <div className="entities-field" data-field-key={`fields.${fieldKey}`}>
      <label htmlFor={inputId} className="entities-field__label">
        {label}
      </label>
      {items.length > 0 ? (
        <ul className="entities-chips">
          {items.map((item, index) => (
            <li key={`${fieldKey}-${index}`} className="entities-chip">
              {isColor && (
                <span
                  className="entities-color-swatch"
                  style={{ backgroundColor: item }}
                  aria-hidden="true"
                />
              )}
              <span>{item}</span>
              <button
                type="button"
                className="entities-chip__remove"
                aria-label={t('entities.fields.removeItem')}
                onClick={() => removeEntry(index)}
              >
                <X size={14} aria-hidden="true" />
              </button>
            </li>
          ))}
        </ul>
      ) : (
        <p className="entities-field__hint">{t('entities.fields.emptyList')}</p>
      )}
      <div className="entities-inline">
        <input
          id={inputId}
          type="text"
          className="entities-input"
          value={draft}
          maxLength={FIELD_TEXT_MAX}
          disabled={atCap}
          aria-label={t('entities.fields.itemInputLabel', { field: label })}
          placeholder={placeholder}
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? errorId : hintId}
          onChange={(event) => setDraft(event.target.value)}
          onKeyDown={(event) => {
            if (event.key === 'Enter') {
              event.preventDefault();
              addEntry();
            }
          }}
        />
        <button
          type="button"
          className="entities-button"
          disabled={atCap || draft.trim() === ''}
          onClick={addEntry}
        >
          {isColor ? t('entities.fields.addColor') : t('entities.fields.addItem')}
        </button>
      </div>
      <p id={hintId} className="entities-field__hint">
        {hint}
      </p>
      {error && (
        <p id={errorId} className="entities-field__error">
          {error}
        </p>
      )}
    </div>
  );
}

export function EntityKindFields({
  kind,
  fields,
  onChange,
  errors,
  readOnly = false,
}: Readonly<EntityKindFieldsProps>) {
  const { t } = useTranslation();
  const baseId = useId();
  const keys = KIND_FIELD_KEYS[kind];

  if (readOnly) {
    const populated = keys.filter((key) => {
      const value = fields[key];
      if (Array.isArray(value)) return value.length > 0;
      return typeof value === 'string' && value.trim() !== '';
    });

    if (populated.length === 0) {
      return <p className="entities-field__hint">{t('entities.detail.overview.noFields')}</p>;
    }

    return (
      <dl className="entities-dl">
        {populated.map((key) => {
          const value = fields[key];
          const label = t(`entities.fields.${kind}.${key}.label`);
          if (Array.isArray(value)) {
            return (
              <div key={key}>
                <dt>{label}</dt>
                <dd>
                  <ul className="entities-chips">
                    {value.map((entry, idx) => (
                      <li key={`${key}-${idx}`} className="entities-chip">
                        {key === 'colors' && (
                          <span
                            className="entities-color-swatch"
                            style={{ backgroundColor: entry }}
                            aria-hidden="true"
                          />
                        )}
                        <span>{entry}</span>
                      </li>
                    ))}
                  </ul>
                </dd>
              </div>
            );
          }
          return (
            <div key={key}>
              <dt>{label}</dt>
              <dd>{typeof value === 'string' ? value : ''}</dd>
            </div>
          );
        })}
      </dl>
    );
  }

  return (
    <>
      {errors?.fields && (
        <p role="alert" className="entities-field__error">
          {errors.fields}
        </p>
      )}
      {keys.map((key) => {
        const label = t(`entities.fields.${kind}.${key}.label`);
        const placeholder = t(`entities.fields.${kind}.${key}.placeholder`);
        const hint = t(`entities.fields.${kind}.${key}.hint`);
        const fieldError = errors?.[`fields.${key}`];

        if (LIST_FIELD_KEYS.has(key)) {
          const raw = fields[key];
          const list = Array.isArray(raw) ? raw : [];
          return (
            <ListFieldEditor
              key={`${kind}-${key}`}
              fieldKey={key}
              label={label}
              placeholder={placeholder}
              hint={hint}
              items={list}
              isColor={key === 'colors'}
              error={fieldError}
              onChange={(next) => onChange?.(key, next)}
            />
          );
        }

        const inputId = `${baseId}-${key}`;
        const hintId = `${baseId}-${key}-hint`;
        const errorId = `${baseId}-${key}-error`;
        const textValue = typeof fields[key] === 'string' ? fields[key] : '';
        const multiline = MULTILINE_FIELDS.has(key);

        return (
          <div key={`${kind}-${key}`} className="entities-field" data-field-key={`fields.${key}`}>
            <label htmlFor={inputId} className="entities-field__label">
              {label}
            </label>
            {multiline ? (
              <textarea
                id={inputId}
                className="entities-textarea"
                value={textValue}
                maxLength={FIELD_TEXT_MAX}
                placeholder={placeholder}
                aria-invalid={fieldError ? true : undefined}
                aria-describedby={fieldError ? errorId : hintId}
                onChange={(event) => onChange?.(key, event.target.value)}
              />
            ) : (
              <input
                id={inputId}
                type="text"
                className="entities-input"
                value={textValue}
                maxLength={FIELD_TEXT_MAX}
                placeholder={placeholder}
                aria-invalid={fieldError ? true : undefined}
                aria-describedby={fieldError ? errorId : hintId}
                onChange={(event) => onChange?.(key, event.target.value)}
              />
            )}
            <p id={hintId} className="entities-field__hint">
              {hint}
            </p>
            {fieldError && (
              <p id={errorId} className="entities-field__error">
                {fieldError}
              </p>
            )}
          </div>
        );
      })}
    </>
  );
}
