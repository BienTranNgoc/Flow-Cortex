import type { Film, FilmScene } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { isMadeAgain, isMaking, shootBegan } from './filmModel';
import { PaidButton, RedoFailed } from './FilmRedoParts';
import type { useFilmPress } from './useFilm';
import type { Drafts } from './useFilmDrafts';

const MAX_NOTE = 300;

interface FilmPictureRedoProps {
  readonly film: Film;
  readonly scene: FilmScene;
  readonly pressing: ReturnType<typeof useFilmPress>;
  readonly drafts: Drafts;
}

/** A scene's picture drawn again, with the change the member asks for. */
export function FilmPictureRedo({ film, scene, pressing, drafts }: FilmPictureRedoProps) {
  const { t } = useTranslation();
  const { picture, position } = scene;
  const key = `picture:${scene.id}`;
  const price = pressing.itemPrice(key, picture.retryCredits);
  const making = isMaking(picture);
  const offered = price !== undefined || (making && pressing.started.has(key));
  const note = drafts.values[key] ?? picture.note ?? '';
  const id = `film-note-${scene.id}`;
  const redraw = async (credits: number) => {
    const taken = await pressing.press({
      action: 'REDO',
      kind: 'PICTURE',
      itemId: scene.id,
      note,
      after: picture.tries,
      credits,
    });
    if (taken) drafts.set(key, undefined);
  };
  return (
    <div className="film-redo">
      {isMadeAgain(film, picture) && (
        <p className="film-muted">
          {t(picture.url ? 'film.redo.drawing' : 'film.redo.drawingNew')}
        </p>
      )}
      <RedoFailed item={picture} />
      {picture.behind && (
        <div className="film-note film-note--warn">
          <p>{t('film.panel.behind')}</p>
        </div>
      )}
      {offered && (
        <>
          <h3>{t('film.redo.picture')}</h3>
          <label className="visually-hidden" htmlFor={id}>
            {t('film.redo.noteLabel', { n: position })}
          </label>
          <textarea
            id={id}
            className="film-field"
            rows={2}
            maxLength={MAX_NOTE}
            placeholder={t('film.redo.notePlaceholder')}
            aria-describedby={`${id}-help`}
            value={note}
            onChange={(event) => drafts.set(key, event.target.value)}
          />
          <p id={`${id}-help`} className="film-muted">
            {t('film.redo.used', { used: note.length, max: MAX_NOTE })}
            {` · ${t('film.redo.noteEmpty')}`}
            {picture.url && ` ${t('film.redo.replaces')}`}
          </p>
          {shootBegan(film) && (
            <p className="film-muted">
              {t(scene.cardText ? 'film.redo.usedAtJoin' : 'film.redo.usedAtShoot')}
            </p>
          )}
          <PaidButton
            label={t(making ? 'film.redo.redrawing' : 'film.redo.redraw')}
            of={t('film.redo.ofScene', { n: position })}
            price={price}
            held={pressing.sending}
            sending={pressing.sendingKey === key}
            onPay={(credits) => void redraw(credits)}
          />
        </>
      )}
    </div>
  );
}
