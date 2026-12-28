import { ImageSquare } from '@phosphor-icons/react/dist/csr/ImageSquare';
import { UserCircle } from '@phosphor-icons/react/dist/csr/UserCircle';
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

/**
 * The pictures and saved characters added, and the question about real people that a start with any
 * of them needs answered.
 */
export function FilmReferencePanel({ references }: FilmReferencesProps) {
  const { t } = useTranslation();
  const { shown, people, confirmed, problem } = references;
  const question = useRef<HTMLFieldSetElement>(null);
  const given = [
    ...references.pictures.map(({ key, url, id }, index) => ({
      key,
      url,
      sending: id === null,
      label: t('film.references.picture', { number: index + 1 }),
      remove: () => references.remove(key),
    })),
    // Numbered as the server numbers them when it refuses one.
    ...references.characters.map(({ id, name }, index) => ({
      key: id,
      url: null,
      sending: false,
      label: t('film.references.character', { number: index + 1, name }),
      remove: () => references.removeCharacter(id),
    })),
  ];
  const consent = t('film.references.confirmation');

  if (given.length === 0 && !problem) return null;
  return (
    <div className="film-refs">
      {given.length > 0 && (
        <ul className="film-refs__list">
          {given.map(({ key, url, sending, label, remove }) => (
            <li key={key} aria-busy={sending}>
              {url === null ? (
                <UserCircle size={32} aria-hidden="true" />
              ) : (
                <img src={url} alt="" />
              )}
              <span>{sending ? t('film.references.sending', { name: label }) : label}</span>
              <button
                type="button"
                className="film-icon-btn"
                aria-label={t('film.references.remove', { name: label })}
                onClick={() => {
                  // This button goes away with its picture, and the question with the last one.
                  const next =
                    given.length > 1 ? question.current : document.getElementById(ADD_BUTTON);
                  next?.focus();
                  remove();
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
      {given.length > 0 && (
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
      {given.length > 0 && shown && (
        <>
          <fieldset>
            <legend>{t('film.references.which')}</legend>
            {given.map(({ key, label }) => (
              <label key={key} className="film-pick">
                <input
                  type="checkbox"
                  checked={people.includes(key)}
                  onChange={(event) => references.markPerson(key, event.target.checked)}
                />
                <span>{label}</span>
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
