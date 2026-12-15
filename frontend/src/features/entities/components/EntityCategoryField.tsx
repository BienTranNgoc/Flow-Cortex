import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { CATEGORY_MAX } from '../entitiesApi';
import { useEntityCategories } from '../hooks/useEntityQueries';

interface EntityCategoryFieldProps {
  readonly value: string;
  readonly onChange: (value: string) => void;
  readonly error?: string | undefined;
}

export function EntityCategoryField({
  value,
  onChange,
  error,
}: Readonly<EntityCategoryFieldProps>) {
  const { t } = useTranslation();
  const inputId = useId();
  const hintId = useId();
  const errorId = useId();
  const suggestionsQuery = useEntityCategories(value);

  const normalized = value.trim().toLowerCase();
  const suggestions = (suggestionsQuery.data?.items ?? [])
    .map((item) => item.label)
    .filter((label) => label.trim().toLowerCase() !== normalized)
    .slice(0, 6);

  return (
    <div className="entities-field">
      <label htmlFor={inputId} className="entities-field__label">
        {t('entities.form.categoryLabel')}
      </label>
      <div className="entities-inline">
        <input
          id={inputId}
          type="text"
          className="entities-input"
          data-field-key="categoryLabel"
          value={value}
          maxLength={CATEGORY_MAX}
          placeholder={t('entities.form.categoryPlaceholder')}
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? errorId : hintId}
          onChange={(event) => onChange(event.target.value)}
        />
        {value !== '' && (
          <button
            type="button"
            className="entities-button entities-button--ghost"
            onClick={() => onChange('')}
          >
            {t('entities.form.categoryClear')}
          </button>
        )}
      </div>

      {suggestions.length > 0 && (
        <ul className="entities-suggestions" aria-label={t('entities.form.suggestionsLabel')}>
          {suggestions.map((label) => (
            <li key={label}>
              <button
                type="button"
                className="entities-suggestion"
                onClick={() => onChange(label)}
              >
                {label}
              </button>
            </li>
          ))}
        </ul>
      )}

      <p id={hintId} className="entities-field__hint">
        {t('entities.form.categoryHint')}
      </p>
      {error && (
        <p id={errorId} className="entities-field__error">
          {error}
        </p>
      )}
    </div>
  );
}
