import { MusicNote } from '@phosphor-icons/react/dist/csr/MusicNote';
import { X } from '@phosphor-icons/react/dist/csr/X';
import { useRef } from 'react';
import { useTranslation } from 'react-i18next';
import type { FilmMusic } from './useFilmMusic';

const ADD_BUTTON = 'film-add-music';

interface FilmOwnMusicProps {
  readonly music: FilmMusic;
}

/** The button that gives the film a music file of the member's own. */
export function FilmOwnMusicButton({ music }: FilmOwnMusicProps) {
  const { t } = useTranslation();
  const input = useRef<HTMLInputElement>(null);

  return (
    <>
      <input
        ref={input}
        type="file"
        hidden
        accept=".mp3,.wav,.m4a"
        aria-label={t('film.music.add')}
        onChange={(event) => {
          const picked = event.target.files?.[0];
          if (picked) music.pick(picked);
          event.target.value = '';
        }}
      />
      <button
        id={ADD_BUTTON}
        type="button"
        className="cortex-btn cortex-btn--secondary film-btn"
        onClick={() => input.current?.click()}
      >
        <MusicNote size={18} aria-hidden="true" />
        {t('film.music.add')}
      </button>
    </>
  );
}

/** The music file picked, with the right the member needs to use it. */
export function FilmOwnMusicPanel({ music }: FilmOwnMusicProps) {
  const { t } = useTranslation();
  const { file, problem } = music;

  if (!file && !problem) return null;
  return (
    <div className="film-refs">
      {file && (
        <>
          <ul className="film-refs__list">
            <li aria-busy={file.id === undefined}>
              <MusicNote size={32} aria-hidden="true" />
              <span>
                {file.id === undefined
                  ? t('film.references.sending', { name: file.name })
                  : file.name}
              </span>
              <button
                type="button"
                className="film-icon-btn"
                aria-label={t('film.references.remove', { name: file.name })}
                onClick={() => {
                  // This button goes away with the file.
                  document.getElementById(ADD_BUTTON)?.focus();
                  music.remove();
                }}
              >
                <X size={18} aria-hidden="true" />
              </button>
            </li>
          </ul>
          <p className="film-muted">{t('film.music.rights')}</p>
        </>
      )}
      {problem && (
        <p role="alert" className="film-bad">
          {t(`film.music.${problem.key}`, { name: problem.name })}
          {problem.detail && ` ${problem.detail}`}
        </p>
      )}
    </div>
  );
}
