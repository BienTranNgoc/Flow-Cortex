import type { Film, FilmScene } from '@flow-cortex/api-client';
import { useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { filmLang, plainText, unsavedCard } from './filmModel';
import type { useFilmPress } from './useFilm';
import type { Drafts } from './useFilmDrafts';

const MAX_CARD_TEXT = 60;

interface FilmCardWordsProps {
  readonly film: Film;
  readonly scene: FilmScene;
  readonly pressing: ReturnType<typeof useFilmPress>;
  readonly drafts: Drafts;
}

/** The words of a card, changed for nothing while the server offers it. */
export function FilmCardWords({ film, scene, pressing, drafts }: FilmCardWordsProps) {
  const { t } = useTranslation();
  const field = useRef<HTMLInputElement>(null);
  if (!scene.cardTextOpen) return null;
  const key = `card:${scene.id}`;
  const text = drafts.values[key] ?? scene.cardText ?? '';
  const id = `film-card-${scene.id}`;
  const sending = pressing.sendingKey === key;
  const unsaved = unsavedCard({ ...film, scenes: [scene] }, drafts.values) !== undefined;
  const save = async () => {
    if (pressing.sending) return;
    const taken = await pressing.press({ action: 'CARD', sceneId: scene.id, text, credits: 0 });
    if (taken) drafts.sent(key, text);
  };
  const keepOld = () => {
    drafts.set(key, undefined);
    field.current?.focus();
  };
  return (
    <div className="film-redo">
      <label htmlFor={id}>{t('film.card.label', { n: scene.position })}</label>
      {/* No maxLength: it counts a letter typed with separate accents more than once. */}
      <input
        ref={field}
        id={id}
        className="film-field"
        lang={filmLang(film)}
        autoComplete="off"
        aria-describedby={`${id}-help`}
        value={text}
        onChange={(event) => drafts.set(key, event.target.value)}
        onKeyDown={(event) => {
          if (event.key === 'Enter' && !event.nativeEvent.isComposing) void save();
        }}
      />
      <p id={`${id}-help`} className="film-muted">
        {t('film.redo.used', { used: [...plainText(text)].length, max: MAX_CARD_TEXT })}
        {` · ${t('film.card.help')}`}
      </p>
      <div className="film-redo film-redo--row">
        <button
          type="button"
          className="cortex-btn cortex-btn--secondary film-btn"
          aria-disabled={pressing.sending}
          aria-busy={sending}
          onClick={() => void save()}
        >
          <span>
            {t('film.card.save')}
            <span className="visually-hidden">
              {' '}
              {t('film.redo.ofScene', { n: scene.position })}
            </span>
          </span>
          <span className="film-btn__price">{t('film.card.free')}</span>
        </button>
        {unsaved && !sending && (
          <button type="button" className="cortex-btn cortex-btn--ghost film-btn" onClick={keepOld}>
            {t('film.card.keepOld')}
          </button>
        )}
      </div>
      {sending && (
        <p className="film-muted" role="status">
          {t('film.action.sending')}
        </p>
      )}
    </div>
  );
}
