import { ImageSquare } from '@phosphor-icons/react/dist/csr/ImageSquare';
import { X } from '@phosphor-icons/react/dist/csr/X';
import { useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { MAX_PICTURES, type FilmReferences } from './useFilmReferences';

const ADD_BUTTON = 'film-add-picture';

interface FilmReferencesProps {
  readonly references: FilmReferences;
}

/** The button that adds pictures; it counts those already there. */
export function FilmReferenceButton({ references }: FilmReferencesProps) {
  const { t } = useTranslation();
  const input = useRef<HTMLInputElement>(null);
  const count = references.pictures.length;

  return (
    <>
      <input
        ref={input}
        type="file"
        hidden
        multiple
        accept="image/jpeg,image/png,image/webp"
        aria-label={t('film.references.pictures')}
        onChange={(event) => {
          references.add([...(event.target.files ?? [])]);
          event.target.value = '';
        }}
      />
      <button
        id={ADD_BUTTON}
        type="button"
        className="cortex-btn cortex-btn--secondary film-btn"
        disabled={count >= MAX_PICTURES}
        onClick={() => input.current?.click()}
      >
        <ImageSquare size={18} aria-hidden="true" />
        {t('film.references.pictures')}
        {count > 0 && ` ${count}/${MAX_PICTURES}`}
      </button>
    </>
  );
}

/** The pictures added, and the question about real people that a start with any of them needs answered. */
export function FilmReferencePanel({ references }: FilmReferencesProps) {
  const { t } = useTranslation();
  const { shown, people, confirmed, problem } = references;
  const question = useRef<HTMLFieldSetElement>(null);
  const pictures = references.pictures.map((picture, index) => ({
    ...picture,
    label: t('film.references.picture', { number: index + 1 }),
  }));
  const consent = t('film.references.confirmation');

  if (pictures.length === 0 && !problem) return null;
  return (
    <div className="film-refs">
      {pictures.length > 0 && (
        <ul className="film-refs__list">
          {pictures.map(({ key, url, id, label }) => (
            <li key={key} aria-busy={id === null}>
              <img src={url} alt="" />
              <span>{id === null ? t('film.references.sending', { name: label }) : label}</span>
              <button
                type="button"
                className="film-icon-btn"
                aria-label={t('film.references.remove', { name: label })}
                onClick={() => {
                  // This button goes away with its picture, and the question with the last one.
                  const next =
                    pictures.length > 1 ? question.current : document.getElementById(ADD_BUTTON);
                  next?.focus();
                  references.remove(key);
                }}
              >
                <X size={18} aria-hidden="true" />
              </button>
            </li>
          ))}
        </ul>
      )}
      {problem && (
        <p role="alert" className="film-bad">
          {t(`film.references.${problem.key}`, { name: problem.name })}
          {problem.detail && ` ${problem.detail}`}
        </p>
      )}
      {pictures.length > 0 && (
        <fieldset ref={question} tabIndex={-1}>
          <legend>{t('film.references.question')}</legend>
          {[false, true].map((value) => (
            <label key={String(value)} className="film-pick">
              <input
                type="radio"
                name="film-real-people"
                checked={shown === value}
                onChange={() => references.answer(value)}
              />
              {t(value ? 'film.references.yes' : 'film.references.no')}
            </label>
          ))}
        </fieldset>
      )}
      {pictures.length > 0 && shown && (
        <>
          <fieldset>
            <legend>{t('film.references.which')}</legend>
            {pictures.map(({ key, label }) => (
              <label key={key} className="film-pick">
                <input
                  type="checkbox"
                  checked={people.includes(key)}
                  onChange={(event) => references.markPerson(key, event.target.checked)}
                />
                {label}
              </label>
            ))}
          </fieldset>
          <label className="film-pick">
            <input
              type="checkbox"
              checked={confirmed}
              onChange={(event) => references.confirm(event.target.checked ? consent : null)}
            />
            {consent}
          </label>
        </>
      )}
    </div>
  );
}
