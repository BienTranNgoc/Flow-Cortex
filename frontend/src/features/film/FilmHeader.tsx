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
import { CHECK_KEY, type useFilmPress } from './useFilm';
import type { useSceneCheck } from './useSceneCheck';

interface FilmHeaderProps {
  readonly film: Film;
  readonly titleRef: Ref<HTMLHeadingElement>;
  readonly pressing: ReturnType<typeof useFilmPress>;
  readonly checks: ReturnType<typeof useSceneCheck>;
  /** Something is made again: the shoot button stays and waits. */
  readonly waiting: boolean;
  /** The same for a partly shot film: the button to go on stays and waits. */
  readonly changing: boolean;
  /** The position of a card with words not saved: the shoot, which closes them for good, waits. */
  readonly unsavedCard: number | undefined;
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
  // A newer film is on offer or in the making.
  const old = film.status === 'FINISHING' || !!film.rebuild;
  return (
    <button
      type="button"
      className={`cortex-btn cortex-btn--${old ? 'secondary' : 'primary'} film-btn`}
      aria-busy={reading}
      onClick={() => void download()}
    >
      {t(old ? 'film.action.downloadOld' : 'film.action.download')}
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
  const unsaved = offer?.action === 'SHOOT' && !unknown ? props.unsavedCard : undefined;
  // The rebuild waits for what is being made; the button stays and says so.
  const held = !offer && film.status === 'DONE' && !!film.rebuild;
  const heldCredits = held ? film.rebuild?.credits : film.shootCredits;
  const credits = offer ? offer.credits : heldCredits;
  const heldLabel = () => {
    if (held) return t('film.action.rebuild');
    return changing
      ? offerLabel(film, { action: 'RESUME' } as FilmOffer, t)
      : t('film.action.shoot', { seconds: film.seconds });
  };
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
      <FilmMenu film={film} checks={props.checks} />
      <div className="film-head__action">
        <div className="film-head__buttons">
          {(offer || waiting || changing || held) && (
            <button
              type="button"
              className="cortex-btn cortex-btn--primary film-btn"
              aria-disabled={!offer || unknown || unsaved !== undefined || pressing.sending}
              aria-busy={pressing.sending && !pressing.sendingKey}
              aria-describedby="film-why"
              onClick={() => {
                if (offer && unsaved === undefined) void pressing.press(offer);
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
          {film.film?.downloadUrl && <Download film={film} onRead={onRead} />}
        </div>
        <p id="film-why" className="film-muted" role="status">
          {unknown && t('film.action.noPrice')}
          {unsaved !== undefined && t('film.card.holdsShoot', { n: unsaved })}
          {waiting && t('film.redo.wait')}
          {changing && t('film.redo.waitShot')}
          {held && t('film.rebuild.wait')}
          {pressing.sending &&
            (!pressing.sendingKey || pressing.sendingKey === CHECK_KEY) &&
            t('film.action.sending')}
        </p>
      </div>
    </header>
  );
}
