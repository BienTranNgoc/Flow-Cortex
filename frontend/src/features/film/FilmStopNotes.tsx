import type { Film } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { failureText, rebuildFailure, shootBegan } from './filmModel';

/** Why the storyboard waits for a press: only a price above the ceiling is «more than agreed». */
function boardNote(film: Film, price: number | null | undefined): string {
  if (price == null) return 'film.cost.boardUnknown';
  const { ceilingCredits, spentCredits } = film;
  return ceilingCredits != null && spentCredits + price > ceilingCredits
    ? 'film.cost.boardOver'
    : 'film.cost.boardCheck';
}

/** Above the player: why the film failed or stopped, told here and nowhere else. */
export function FilmStopNotes({ film }: Readonly<{ film: Film }>) {
  const { t } = useTranslation();
  const rebuild = rebuildFailure(film, t);
  if (rebuild) {
    return (
      <div className="film-note film-note--bad">
        <p>{rebuild}</p>
      </div>
    );
  }
  if (film.status !== 'STORYBOARD' && film.status !== 'FAILED' && !film.failureCode) return null;
  const offer = film.offers[0];
  const { clipsDone, clipsTotal } = film.progress;
  const stopped =
    offer?.action === 'RESUME' && !film.failureCode && clipsDone > 0 && clipsDone < clipsTotal;
  return (
    <>
      {(film.failureCode || film.status === 'FAILED') && (
        <div className="film-note film-note--bad">
          <p>{failureText(film.failureCode, t)}</p>
          {shootBegan(film) && <p>{t('film.cost.kept')}</p>}
        </div>
      )}
      {stopped && (
        <div className="film-note film-note--warn">
          <p>{t('film.cost.stopped', { count: clipsTotal - clipsDone })}</p>
        </div>
      )}
      {offer?.action === 'STORYBOARD' && (
        <div className="film-note film-note--warn">
          <p>{t(boardNote(film, offer.credits))}</p>
        </div>
      )}
    </>
  );
}
