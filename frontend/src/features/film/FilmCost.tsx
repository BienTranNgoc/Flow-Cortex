import type { Film } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { activeLocale } from '../../lib/i18n';
import { formatCredits } from '../credits/formatCredits';
import { useBalance } from '../credits/useBalance';
import { clipFailed, shootBegan } from './filmModel';

function ShootProgress({ film }: Readonly<{ film: Film }>) {
  const { t } = useTranslation();
  const { clipsDone, clipsTotal } = film.progress;
  const running = film.scenes.filter((scene) => scene.clip.state === 'RUNNING').length;
  const failed = film.scenes.filter(clipFailed).length;
  return (
    <section className="film-card film-cost">
      <h2>{t('film.progress.shot', { done: clipsDone, total: clipsTotal })}</h2>
      <div
        className="film-bar"
        role="progressbar"
        aria-label={t('film.progress.label')}
        aria-valuemin={0}
        aria-valuemax={clipsTotal}
        aria-valuenow={clipsDone}
      >
        <i style={{ width: `${clipsTotal ? (clipsDone / clipsTotal) * 100 : 0}%` }} />
      </div>
      {running > 0 && <p>{t('film.progress.running', { count: running })}</p>}
      {failed > 0 && <p>{t('film.progress.failed', { count: failed })}</p>}
      {film.waitingForTurn ? (
        <p>{t('film.progress.waiting')}</p>
      ) : (
        <p className="film-muted">{t('film.progress.close')}</p>
      )}
    </section>
  );
}

/** The music the film will have once it is put together. */
function Music({ film }: Readonly<{ film: Film }>) {
  const { t } = useTranslation();
  return (
    <p className="film-muted">
      {film.music
        ? t('film.cost.music', { mood: t(`film.mood.${film.music}`) })
        : t('film.cost.noMusic')}
    </p>
  );
}

/** Under the strip: the price of what is left, or how far the work is. */
export function FilmCost({ film, waiting }: Readonly<{ film: Film; waiting: boolean }>) {
  const { t } = useTranslation();
  const wallet = useBalance();
  if (film.status === 'SHOOTING') return <ShootProgress film={film} />;
  // The price of the film stays in sight while something is made again.
  if (film.waitingForTurn && !waiting) {
    return (
      <section className="film-card film-cost">
        <p>{t('film.progress.waiting')}</p>
        {film.film && <p className="film-muted">{t('film.rebuild.keeps')}</p>}
      </section>
    );
  }
  if (film.status === 'FINISHING') {
    return (
      <section className="film-card film-cost">
        <p className="film-running">
          {t(film.film ? 'film.rebuild.running' : 'film.progress.finishing')}
        </p>
        <p className="film-muted">{t(film.film ? 'film.rebuild.keeps' : 'film.progress.close')}</p>
      </section>
    );
  }
  if (film.status === 'DONE') {
    if (!film.rebuild) return null;
    return (
      <section className="film-card film-cost">
        <h2>{t('film.rebuild.title')}</h2>
        <p>{t('film.rebuild.what')}</p>
        <Music film={film} />
      </section>
    );
  }

  const offer = film.offers[0];
  const { clipsDone, clipsTotal } = film.progress;
  const price = (amount: number) =>
    t('film.cost.points', { price: formatCredits(amount, activeLocale()) });
  const total = waiting ? film.shootCredits : offer?.credits;
  if (total == null || total <= 0) return null;
  const began = shootBegan(film);
  // A resume before any clip is of the storyboard while a part of it is still to be made.
  const boardRest =
    offer?.action === 'STORYBOARD' ||
    (offer?.action === 'RESUME' &&
      !began &&
      film.progress.storyboardDone < film.progress.storyboardTotal);
  let heading = 'film.cost.toFilm';
  if (boardRest) heading = 'film.cost.restBoard';
  else if (began) heading = 'film.cost.rest';
  const toShoot = film.scenes.filter((scene) => scene.clip.state !== 'DONE');
  const { shootClipCredits, shootFinishCredits, shootCredits } = film;
  return (
    <section className="film-card film-cost">
      <h2>{t(heading)}</h2>
      {film.waitingForTurn && <p>{t('film.progress.waiting')}</p>}
      {clipsDone > 0 && <p>{t('film.cost.shot', { done: clipsDone, total: clipsTotal })}</p>}
      {boardRest && (
        <p>
          {shootCredits == null
            ? t('film.cost.shootApart')
            : t('film.cost.shootApartPrice', {
                price: formatCredits(shootCredits, activeLocale()),
              })}
        </p>
      )}
      <dl>
        {!boardRest && shootClipCredits != null && shootFinishCredits != null && (
          <>
            {toShoot.length > 0 && (
              <>
                <dt>
                  {t('film.cost.clips', {
                    count: toShoot.length,
                    seconds: toShoot.reduce((sum, scene) => sum + scene.seconds, 0),
                  })}
                </dt>
                <dd>{price(shootClipCredits)}</dd>
              </>
            )}
            <dt>{t('film.cost.finishing')}</dt>
            <dd>{price(shootFinishCredits)}</dd>
          </>
        )}
        <dt>{t('film.cost.total')}</dt>
        <dd>{price(total)}</dd>
        {wallet && (
          <>
            <dt>{t('film.cost.have')}</dt>
            <dd>{price(wallet.balance)}</dd>
            <dt>{t(total > wallet.balance ? 'film.cost.short' : 'film.cost.after')}</dt>
            <dd>{price(Math.abs(wallet.balance - total))}</dd>
          </>
        )}
      </dl>
      {!boardRest && <Music film={film} />}
      {wallet && total > wallet.balance && (
        <Link to="/billing/topup" className="action-link">
          {t('film.action.addCredits')}
        </Link>
      )}
    </section>
  );
}
