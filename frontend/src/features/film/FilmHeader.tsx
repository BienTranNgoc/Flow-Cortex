import type { Film, FilmOffer } from '@flow-cortex/api-client';
import { CaretLeft } from '@phosphor-icons/react/dist/csr/CaretLeft';
import { useState, type Ref } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { activeLocale } from '../../lib/i18n';
import { startDownload } from '../assets/assetDownload';
import { formatCredits } from '../credits/formatCredits';
import { useBalance } from '../credits/useBalance';
import { FilmMenu } from './FilmMenu';
import { filmLang, offerLabel, statusText } from './filmModel';
import type { useFilmPress } from './useFilm';

interface FilmHeaderProps {
  readonly film: Film;
  readonly titleRef: Ref<HTMLHeadingElement>;
  readonly pressing: ReturnType<typeof useFilmPress>;
  /** Something is made again: the shoot button stays and waits. */
  readonly waiting: boolean;
  /** The same for a partly shot film: the button to go on stays and waits. */
  readonly changing: boolean;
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

export function FilmHeader(props: FilmHeaderProps) {
  const { film, titleRef, pressing, waiting, changing, onRead } = props;
  const { t } = useTranslation();
  const wallet = useBalance();
  const price = (amount: number) => formatCredits(amount, activeLocale());
  const offer = film.offers[0];
  const unknown = offer !== undefined && offer.credits == null;
  const credits = offer ? offer.credits : film.shootCredits;
  const heldLabel = () =>
    changing
      ? offerLabel(film, { action: 'RESUME' } as FilmOffer, t)
      : t('film.action.shoot', { seconds: film.seconds });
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
        <FilmMenu film={film} />
        {(offer || waiting || changing) && (
          <button
            type="button"
            className="cortex-btn cortex-btn--primary film-btn"
            aria-disabled={!offer || unknown || pressing.sending}
            aria-busy={pressing.sending && !pressing.sendingKey}
            aria-describedby="film-why"
            onClick={() => {
              if (offer) void pressing.press(offer);
            }}
          >
            {offer ? offerLabel(film, offer, t) : heldLabel()}
            {!!credits && (
              <span className="film-btn__price">
                {t('film.action.points', { price: price(credits) })}
              </span>
            )}
          </button>
        )}
        {film.status === 'DONE' && film.film?.downloadUrl && (
          <Download film={film} onRead={onRead} />
        )}
        <p id="film-why" className="film-muted" role="status">
          {unknown && t('film.action.noPrice')}
          {waiting && t('film.redo.wait')}
          {changing && t('film.redo.waitShot')}
          {pressing.sending && !pressing.sendingKey && t('film.action.sending')}
        </p>
      </div>
    </header>
  );
}
