import type { Film, FilmEntry, FilmScene } from '@flow-cortex/api-client';
import { useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { drawingOf, isMaking, redoFailureText, showing } from './filmModel';
import { FilmPicture } from './FilmPicture';
import { PaidButton } from './FilmRedoParts';
import type { useFilmPress } from './useFilm';
import type { Drafts } from './useFilmDrafts';

const MAX_CHANGE = 300;

/** As the server keeps a change: outer and repeated spaces do not count. */
const plain = (text: string | null | undefined) => (text ?? '').trim().replace(/\s+/g, ' ');

interface TryProps {
  readonly film: Film;
  readonly pressing: ReturnType<typeof useFilmPress>;
  readonly drafts: Drafts;
}

interface FilmTryChangeProps extends TryProps {
  readonly scene: FilmScene;
  readonly onExpired: () => void;
}

/** A change of a shot scene, seen on its picture before the scene is shot again. */
export function FilmTryChange({ film, scene, pressing, drafts, onExpired }: FilmTryChangeProps) {
  const { t } = useTranslation();
  const { picture, clip, position } = scene;
  // The server sends `null` for a missing one.
  const preview = scene.preview ?? undefined;
  const drawn = preview?.drawing;
  const tryKey = `try:${scene.id}`;
  const applyKey = `apply:${scene.id}`;
  const drawing = drawn !== undefined && isMaking(drawn);
  const shooting = isMaking(clip);
  const draft = drafts.values[tryKey];
  // Kept after the press, so that a failed preview is asked for again with it, until one has it.
  const settled = drawn?.state === 'DONE' && !drawn.failureCode && plain(draft) === drawn.note;
  useEffect(() => {
    if (draft !== undefined && settled) drafts.set(tryKey, undefined);
  });

  const text = draft ?? preview?.failedChange ?? drawn?.note ?? '';
  const looks = [...film.characters, ...film.places]
    .filter((entry) => scene.newLooks.includes(entry.id))
    .map((entry) => entry.name);
  let busy: string | undefined;
  if (drawing) busy = 'film.try.drawing';
  else if (shooting) busy = 'film.try.shooting';
  else if (film.status === 'FINISHING') busy = 'film.try.building';
  const waits = busy ?? (plain(text) ? undefined : 'film.try.empty');
  /** A scene at rest offers both presses always, so without a price the price is not known. */
  const priceOf = (key: string, credits: number | null | undefined) =>
    busy ? undefined : (pressing.itemPrice(key, credits) ?? null);

  const tryIt = (credits: number) =>
    void pressing.press({
      action: 'TRY',
      sceneId: scene.id,
      change: text,
      after: picture.tries,
      credits,
    });
  const apply = (credits: number) => {
    if (!preview?.id) return;
    const direction = drafts.values[`clip:${scene.id}`];
    void pressing.press({
      action: 'RESHOOT',
      sceneId: scene.id,
      after: clip.tries,
      preview: preview.id,
      // A direction typed for the next take is for this one.
      ...(direction !== undefined && { note: direction }),
      credits,
    });
  };

  let label = 'film.try.draw';
  if (drawing) label = 'film.try.drawingNow';
  else if (preview?.id) label = 'film.try.drawAgain';
  const id = `film-try-${scene.id}`;
  const of = t('film.redo.ofScene', { n: position });
  return (
    <div className="film-redo">
      <h3>{t('film.try.title')}</h3>
      <p className="film-muted">{t('film.try.help')}</p>
      <label className="visually-hidden" htmlFor={id}>
        {t('film.try.label', { n: position })}
      </label>
      <textarea
        id={id}
        className="film-field"
        rows={2}
        maxLength={MAX_CHANGE}
        placeholder={t('film.try.example')}
        aria-describedby={`${id}-count`}
        value={text}
        onChange={(event) => drafts.set(tryKey, event.target.value)}
      />
      <p id={`${id}-count`} className="film-muted">
        {t('film.redo.used', { used: text.length, max: MAX_CHANGE })}
        {looks.length > 0 && ` · ${t('film.try.withLooks', { who: looks.join(', ') })}`}
      </p>
      <PaidButton
        label={t(label)}
        of={of}
        price={priceOf(tryKey, scene.changeCredits)}
        held={pressing.sending || waits !== undefined}
        sending={pressing.sendingKey === tryKey}
        onPay={tryIt}
      />
      {waits && <p className="film-muted">{t(waits)}</p>}
      {drawn?.failureCode && !drawing && (
        <p className="film-bad">
          {t('film.try.failed')} {redoFailureText(drawn.failureCode, t)}
        </p>
      )}
      {preview?.id && drawn && (
        <>
          <div className="film-pair">
            <figure>
              <FilmPicture item={picture} onExpired={onExpired} />
              <figcaption>{t('film.takes.inUse')}</figcaption>
            </figure>
            <figure>
              <FilmPicture item={drawn} onExpired={onExpired} />
              <figcaption>{t('film.try.preview')}</figcaption>
            </figure>
          </div>
          <p>{t('film.try.into')}</p>
          <PaidButton
            label={t('film.try.shoot')}
            of={of}
            price={priceOf(applyKey, clip.retryCredits)}
            held={pressing.sending || busy !== undefined}
            sending={pressing.sendingKey === applyKey}
            onPay={apply}
          />
          <p className="film-muted">{t('film.try.shootHelp')}</p>
        </>
      )}
    </div>
  );
}

interface FilmTryLookProps extends TryProps {
  readonly entry: FilmEntry;
  readonly place: boolean;
}

/**
 * Another look in a finished film: its sample picture and a preview of each scene but the cards,
 * and no clip.
 */
export function FilmTryLook({ film, entry, place, pressing, drafts }: FilmTryLookProps) {
  const { t } = useTranslation();
  const { picture, name } = entry;
  const key = `look:${entry.id}`;
  const scenes = showing(film, entry.id).filter((scene) => !scene.cardText);
  const draft = drafts.values[key];
  const settled = picture.state === 'DONE' && !picture.failureCode;
  const taken = settled && !!picture.note && plain(draft) === picture.note;
  useEffect(() => {
    if (draft !== undefined && taken) drafts.set(key, undefined);
  });
  if (scenes.length === 0) return null;

  const text = draft ?? picture.note ?? '';
  const drawing = isMaking(picture) || scenes.some((scene) => isMaking(drawingOf(scene)));
  let busy: string | undefined;
  if (drawing) busy = 'film.try.lookDrawing';
  else if (scenes.some((scene) => isMaking(scene.clip))) busy = 'film.try.lookShooting';
  else if (film.status === 'FINISHING') busy = 'film.try.building';
  let waits = busy;
  if (!waits && !plain(text)) waits = 'film.look.empty';
  else if (!waits && plain(text).toLowerCase() === plain(picture.note).toLowerCase()) {
    waits = 'film.look.same';
  }
  const lacking = scenes.filter(
    ({ newLooks, preview }) =>
      newLooks.includes(entry.id) && (!preview?.id || preview.drawing.failureCode),
  );
  const id = `film-look-${entry.id}`;
  return (
    <div className="film-redo">
      <label htmlFor={id}>{t('film.look.label', { who: name })}</label>
      <textarea
        id={id}
        className="film-field"
        rows={2}
        maxLength={MAX_CHANGE}
        placeholder={t(place ? 'film.look.examplePlace' : 'film.look.exampleCharacter')}
        aria-describedby={`${id}-help`}
        value={text}
        onChange={(event) => drafts.set(key, event.target.value)}
      />
      <p id={`${id}-help`} className="film-muted">
        {t('film.redo.used', { used: text.length, max: MAX_CHANGE })}
        {` · ${t('film.try.lookHelp', { count: scenes.length })}`}
        {scenes.some((scene) => scene.preview?.id) && ` ${t('film.try.lookReplaces')}`}
      </p>
      <PaidButton
        label={drawing ? t('film.try.drawingNow') : t('film.try.look', { count: scenes.length })}
        of={t('film.redo.ofWho', { who: name })}
        price={busy ? undefined : (pressing.itemPrice(key, entry.lookCredits) ?? null)}
        held={pressing.sending || waits !== undefined}
        sending={pressing.sendingKey === key}
        onPay={(credits) =>
          void pressing.press({
            action: 'LOOK',
            subjectId: entry.id,
            change: text,
            after: picture.tries,
            credits,
          })
        }
      />
      {waits && <p className="film-muted">{t(waits)}</p>}
      {!busy && lacking.length > 0 && (
        <p className="film-muted">
          {t('film.try.lookLacking', { list: lacking.map((scene) => scene.position).join(', ') })}
        </p>
      )}
    </div>
  );
}
