import { X } from '@phosphor-icons/react';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { TAG_MAX, TAGS_MAX } from '../entitiesApi';
import { addTag, normalizeTagKey } from '../entityRules';
import { useEntityTags } from '../hooks/useEntityQueries';

interface EntityTagsFieldProps {
  readonly tags: readonly string[];
  readonly onChange: (tags: string[]) => void;
  readonly error?: string | undefined;
}

export function EntityTagsField({
  tags,
  onChange,
  error,
}: Readonly<EntityTagsFieldProps>) {
  const { t } = useTranslation();
  const inputId = useId();
  const hintId = useId();
  const errorId = useId();
  const [draft, setDraft] = useState('');
  const suggestionsQuery = useEntityTags(draft);

  const atCap = tags.length >= TAGS_MAX;
  const existingKeys = new Set(tags.map(normalizeTagKey));
  const suggestions = (suggestionsQuery.data?.items ?? [])
    .map((item) => item.tag)
    .filter((tag) => !existingKeys.has(normalizeTagKey(tag)))
    .slice(0, 6);

  function handleAdd(raw: string) {
    const next = addTag(tags, raw);
    if (next.length !== tags.length) {
      onChange(next);
    }
    setDraft('');
  }

  function handleRemove(index: number) {
    onChange(tags.filter((_, idx) => idx !== index));
  }

  return (
    <div className="entities-field">
      <label htmlFor={inputId} className="entities-field__label">
        {t('entities.form.tagsLabel')}
      </label>
      {tags.length > 0 ? (
        <ul className="entities-chips">
          {tags.map((tag, index) => (
            <li key={tag} className="entities-chip">
              <span>{tag}</span>
              <button
                type="button"
                className="entities-chip__remove"
                aria-label={t('entities.form.tagsRemove', { tag })}
                onClick={() => handleRemove(index)}
              >
                <X size={14} aria-hidden="true" />
              </button>
            </li>
          ))}
        </ul>
      ) : (
        <p className="entities-field__hint">{t('entities.form.tagsEmpty')}</p>
      )}

      <div className="entities-inline">
        <input
          id={inputId}
          type="text"
          className="entities-input"
          data-field-key="tags"
          value={draft}
          maxLength={TAG_MAX}
          disabled={atCap}
          placeholder={t('entities.form.tagsPlaceholder')}
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? errorId : hintId}
          onChange={(event) => setDraft(event.target.value)}
          onKeyDown={(event) => {
            if (event.key === 'Enter') {
              event.preventDefault();
              handleAdd(draft);
            }
          }}
        />
        <button
          type="button"
          className="entities-button"
          disabled={atCap || draft.trim() === ''}
          onClick={() => handleAdd(draft)}
        >
          {t('entities.form.tagsAdd')}
        </button>
      </div>

      {!atCap && suggestions.length > 0 && (
        <ul className="entities-suggestions" aria-label={t('entities.form.suggestionsLabel')}>
          {suggestions.map((suggestion) => (
            <li key={suggestion}>
              <button
                type="button"
                className="entities-suggestion"
                onClick={() => handleAdd(suggestion)}
              >
                {suggestion}
              </button>
            </li>
          ))}
        </ul>
      )}

      <p id={hintId} className="entities-field__hint">
        {atCap
          ? t('entities.form.tagsLimit', { max: TAGS_MAX })
          : t('entities.form.tagsHint', { max: TAGS_MAX })}
      </p>
      {error && (
        <p id={errorId} className="entities-field__error">
          {error}
        </p>
      )}
    </div>
  );
}
