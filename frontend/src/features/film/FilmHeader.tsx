import type { Film } from '@flow-cortex/api-client';
import { CaretLeft } from '@phosphor-icons/react/dist/csr/CaretLeft';
import { useState, type Ref } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { activeLocale } from '../../lib/i18n';
import { startDownload } from '../assets/assetDownload';
import { formatCredits } from '../credits/formatCredits';
import { useBalance } from '../credits/useBalance';
import { filmLang, offerLabel, statusText } from './filmModel';
import type { useFilmPress } from './useFilm';

interface FilmHeaderProps {
  readonly film: Film;
  readonly titleRef: Ref<HTMLHeadingElement>;
  readonly pressing: ReturnType<typeof useFilmPress>;
  /** Reads the film again, for a link that is still good. */
  readonly onRead: () => Promise<Film | undefined>;
}

function Download({ film, onRead }: Pick<FilmHeaderProps, 'film' | 'onRead'>) {
  const { t } = useTranslation();
  const [reading, setReading] = useState(false);
  const download = async () => {
    if (reading) return;
    setReading(true);
    const url = (await onRead())?.film?.downloadUrl;
    setReading(false);
    if (url) startDownload(url, `${film.title ?? 'film'}.mp4`);
  };
  return (
    <button
      type="button"
      className="cortex-btn cortex-btn--primary film-btn"
      aria-busy={reading}
      onClick={() => void download()}
    >
      {t('film.action.download')}
    </button>
  );
}

export function FilmHeader({ film, titleRef, pressing, onRead }: FilmHeaderProps) {
  const { t } = useTranslation();
  const wallet = useBalance();
  const price = (amount: number) => formatCredits(amount, activeLocale());
  const offer = film.offers[0];
  const unknown = offer !== undefined && offer.credits == null;
  return (
    <header className="film-head">
      <Link to="/films" className="film-icon-btn" aria-label={t('film.page.back')}>
        <CaretLeft size={20} aria-hidden="true" />
      </Link>
      <div className="film-head__text">
        <div className="film-head__title">
          <h1 ref={titleRef} tabIndex={-1} lang={film.title ? filmLang(film) : undefined}>
            {film.title ?? t('film.page.untitled')}
          </h1>
          <span className="film-chip">{statusText(film, t)}</span>
        </div>
        <p className="film-facts">
          {film.scenes.length > 0 && (
            <>
              <span>{t('film.page.scenes', { count: film.scenes.length })}</span>
              <span>{t('film.page.seconds', { count: film.seconds })}</span>
            </>
          )}
          {film.spentCredits > 0 && (
            <span>{t('film.page.spent', { price: price(film.spentCredits) })}</span>
          )}
          {wallet && <strong>{t('film.page.balance', { price: price(wallet.balance) })}</strong>}
        </p>
      </div>
      <div className="film-head__action">
        {offer && (
          <button
            type="button"
            className="cortex-btn cortex-btn--primary film-btn"
            aria-disabled={unknown || pressing.sending}
            aria-busy={pressing.sending && !pressing.sendingScene}
            aria-describedby="film-why"
            onClick={() => void pressing.press(offer)}
          >
            {offerLabel(film, offer, t)}
            {!!offer.credits && (
              <span className="film-btn__price">
                {t('film.action.points', { price: price(offer.credits) })}
              </span>
            )}
          </button>
        )}
        {film.status === 'DONE' && film.film?.downloadUrl && (
          <Download film={film} onRead={onRead} />
        )}
        <p id="film-why" className="film-muted" role="status">
          {unknown && t('film.action.noPrice')}
          {pressing.sending && !pressing.sendingScene && t('film.action.sending')}
        </p>
      </div>
    </header>
  );
}
