import type { Film, FilmScene, FilmTake } from '@flow-cortex/api-client';
import { useEffect, useRef, useState, type ReactNode, type RefObject } from 'react';
import { useTranslation } from 'react-i18next';
import { clipWaits, drawingOf, filmLang, isMadeAgain, isMaking } from './filmModel';
import { PaidButton, RedoFailed } from './FilmRedoParts';
import { FilmSceneCheck } from './FilmSceneCheck';
import type { useFilmPress } from './useFilm';
import type { Drafts } from './useFilmDrafts';
import { useStableUrl } from './useStableUrl';

const MAX_DIRECTION = 300;

interface FilmTakesProps {
  readonly film: Film;
  readonly scene: FilmScene;
  readonly pressing: ReturnType<typeof useFilmPress>;
  readonly drafts: Drafts;
  readonly onExpired: () => void;
}

interface TakeRowProps {
  readonly film: Film;
  readonly scene: FilmScene;
  readonly take: FilmTake;
  /** The mark of the take in use, which gets the focus of the button that chose it. */
  readonly mark: RefObject<HTMLSpanElement>;
  /** `undefined` when no other take can be chosen. */
  readonly onUse: (() => void) | undefined;
  readonly held: boolean;
  readonly onExpired: () => void;
  /** What the check of the clip came to. */
  readonly children: ReactNode;
}

function TakeRow({ film, scene, take, mark, onUse, held, onExpired, children }: TakeRowProps) {
  const { t } = useTranslation();
  const { src, renew } = useStableUrl(take.url, onExpired);
  const names = { n: scene.position, take: take.number };
  return (
    <li className="film-take">
      <video
        src={src}
        poster={take.pictureUrl ?? undefined}
        aria-label={t('film.takes.clip', names)}
        controls
        playsInline
        preload="none"
        onError={renew}
      />
      <div>
        <p>
          <strong>{t('film.takes.number', names)}</strong>
        </p>
        {take.change && (
          <p className="film-muted">
            {t('film.takes.change')} <span lang={filmLang(film)}>{take.change}</span>
          </p>
        )}
        {take.note && (
          <p className="film-muted" lang={filmLang(film)}>
            {take.note}
          </p>
        )}
        {take.inUse && (
          <span ref={mark} className="film-chip" tabIndex={-1}>
            {t('film.takes.inUse')}
          </span>
        )}
        {!take.inUse && onUse && (
          <button
            type="button"
            className="cortex-btn cortex-btn--secondary film-btn"
            aria-disabled={held}
            onClick={() => {
              if (!held) onUse();
            }}
          >
            {t('film.takes.use', names)}
            <span className="visually-hidden"> {t('film.takes.ofScene', names)}</span>
          </button>
        )}
      </div>
      {children}
    </li>
  );
}

/** The made clips of a shot scene: another one can be shot, and an earlier one put back in use. */
export function FilmTakes({ film, scene, pressing, drafts, onExpired }: FilmTakesProps) {
  const { t } = useTranslation();
  const { clip, takes, position } = scene;
  const key = `clip:${scene.id}`;
  const used = takes.find((take) => take.inUse);
  const mark = useRef<HTMLSpanElement>(null);
  const chosen = useRef(false);
  /** Which of the two presses for another clip was used last. */
  const [asSuggested, setAsSuggested] = useState(false);
  // The button that chose a take went away with the choice.
  useEffect(() => {
    if (chosen.current && document.activeElement === document.body) mark.current?.focus();
    chosen.current = false;
  }, [used?.id]);
  const draft = drafts.values[key];
  // Kept after the press, so that a failed clip is asked for again with it, until a clip in use has it.
  useEffect(() => {
    if (draft !== undefined && draft === (used?.note ?? '')) drafts.set(key, undefined);
  });

  const finished = film.status === 'DONE';
  const building = film.status === 'FINISHING';
  const making = isMaking(clip) && (finished || isMadeAgain(film, clip));
  const trying = isMaking(drawingOf(scene));
  const offered = pressing.itemPrice(key, clip.retryCredits);
  // A finished film at rest offers it always, so without a price the price is not known.
  const price = offered === undefined && finished && !making && !trying ? null : offered;
  if (!film.film && price === undefined && !making && !clip.failureCode && takes.length < 2) {
    return null;
  }
  const { choosable } = film;
  const direction = draft ?? used?.note ?? '';
  const id = `film-direction-${scene.id}`;

  const use = async (takeId: string) => {
    chosen.current = true;
    const taken = await pressing.press({ action: 'USE', sceneId: scene.id, takeId, credits: 0 });
    if (!taken) chosen.current = false;
  };
  const reshoot = async (note: string, credits: number, suggested: boolean) => {
    setAsSuggested(suggested);
    await pressing.press({
      action: 'RESHOOT',
      sceneId: scene.id,
      after: clip.tries,
      note,
      credits,
    });
  };
  const sending = pressing.sendingKey === key;

  return (
    <div className="film-redo">
      <h3 id={`${id}-takes`}>{t('film.takes.title')}</h3>
      <ul className="film-takes" aria-labelledby={`${id}-takes`}>
        {takes.map((take) => (
          <TakeRow
            key={take.id}
            film={film}
            scene={scene}
            take={take}
            mark={mark}
            onUse={choosable || building ? () => void use(take.id) : undefined}
            held={pressing.sending || !choosable}
            onExpired={onExpired}
          >
            <FilmSceneCheck
              film={film}
              take={take}
              of={t('film.redo.ofScene', { n: position })}
              price={offered}
              held={pressing.sending}
              sending={sending && asSuggested}
              onReshoot={(note, credits) => void reshoot(note, credits, true)}
            />
          </TakeRow>
        ))}
      </ul>
      {takes.length > 1 && choosable && <p className="film-muted">{t('film.takes.free')}</p>}
      <RedoFailed item={clip} />
      {making && (
        <p className="film-muted">
          {t(clipWaits(scene) ? 'film.takes.waiting' : 'film.takes.shooting')}
          {takes.length > 1 && ` ${t('film.takes.stillCharged')}`}
        </p>
      )}
      {building && <p className="film-muted">{t('film.takes.building')}</p>}
      {finished && trying && <p className="film-muted">{t('film.takes.trying')}</p>}
      {(price !== undefined || making || building || (finished && trying)) && (
        <>
          <label htmlFor={id}>{t('film.takes.direction')}</label>
          <textarea
            id={id}
            className="film-field"
            rows={2}
            maxLength={MAX_DIRECTION}
            placeholder={t('film.takes.example')}
            aria-describedby={`${id}-help`}
            value={direction}
            onChange={(event) => drafts.set(key, event.target.value)}
          />
          <p id={`${id}-help`} className="film-muted">
            {t('film.redo.used', { used: direction.length, max: MAX_DIRECTION })}
            {` · ${t('film.takes.keeps')}`}
          </p>
          <PaidButton
            label={t('film.takes.again')}
            of={t('film.redo.ofScene', { n: position })}
            price={price}
            held={pressing.sending}
            sending={sending && !asSuggested}
            onPay={(credits) => void reshoot(direction, credits, false)}
          />
        </>
      )}
    </div>
  );
}
