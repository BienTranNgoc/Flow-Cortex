import type { Film, FilmEntry, FilmItem } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { isMadeAgain, shootBegan, showing } from './filmModel';
import { PaidButton } from './FilmRedoParts';
import type { useFilmPress } from './useFilm';
import type { Drafts } from './useFilmDrafts';

const MAX_LOOK = 300;

/** As the server compares two changes: case and outer spacing do not count. */
const norm = (text: string | null | undefined) => (text ?? '').trim().toLowerCase();

/** The price of drawing all of `items` again, when each of them is offered. */
function sumOf(items: readonly FilmItem[]): number | undefined {
  return items.every((item) => item.retryCredits != null)
    ? items.reduce((sum, item) => sum + (item.retryCredits as number), 0)
    : undefined;
}

interface ChangeProps {
  readonly film: Film;
  readonly pressing: ReturnType<typeof useFilmPress>;
  readonly drafts: Drafts;
}

interface FilmLookChangeProps extends ChangeProps {
  readonly entry: FilmEntry;
  readonly place: boolean;
}

/** How a character or place looks: changed in every scene that shows it, or on its sheet alone. */
export function FilmLookChange({ film, entry, place, pressing, drafts }: FilmLookChangeProps) {
  const { t } = useTranslation();
  const { picture, name } = entry;
  const lookKey = `look:${entry.id}`;
  const sheetKey = `sheet:${entry.id}`;
  const sheetPrice = pressing.itemPrice(sheetKey, picture.retryCredits);
  const pictures = showing(film, entry.id).map((scene) => scene.picture);
  const tried = pictures.filter((item) => item.tries > 0);
  const making = [picture, ...tried].some((item) => isMadeAgain(film, item));
  const looking = making && pressing.started.has(lookKey);
  const redrawing = making && pressing.started.has(sheetKey);
  if (sheetPrice === undefined && !looking && !redrawing) return null;

  const text = drafts.values[lookKey] ?? picture.note ?? '';
  const sum = making ? undefined : sumOf([picture, ...tried]);
  let waits: string | undefined;
  if (!making) {
    if (!norm(text)) waits = 'film.look.empty';
    else if (norm(text) === norm(picture.note)) waits = 'film.look.same';
    else if (sum === undefined) waits = 'film.look.notReady';
  }
  // A look that changes nothing has no price, which is not an unknown one.
  const lookPrice = waits || sum === undefined ? undefined : pressing.itemPrice(lookKey, sum);
  const change = async (credits: number) => {
    const taken = await pressing.press({
      action: 'LOOK',
      subjectId: entry.id,
      change: text,
      after: picture.tries,
      credits,
    });
    if (taken) drafts.set(lookKey, undefined);
  };
  const redraw = async (credits: number) => {
    const taken = await pressing.press({
      action: 'REDO',
      kind: place ? 'PLACE' : 'CHARACTER',
      itemId: entry.id,
      note: text,
      after: picture.tries,
      credits,
    });
    if (taken) drafts.set(lookKey, undefined);
  };
  const id = `film-look-${entry.id}`;
  const of = t('film.redo.ofWho', { who: name });
  return (
    <div className="film-redo">
      <label htmlFor={id}>{t('film.look.label', { who: name })}</label>
      <textarea
        id={id}
        className="film-field"
        rows={2}
        maxLength={MAX_LOOK}
        placeholder={t(place ? 'film.look.examplePlace' : 'film.look.exampleCharacter')}
        aria-describedby={`${id}-count`}
        value={text}
        onChange={(event) => drafts.set(lookKey, event.target.value)}
      />
      <p id={`${id}-count`} className="film-muted">
        {t('film.redo.used', { used: text.length, max: MAX_LOOK })}
      </p>
      {tried.length > 0 && (
        <>
          <p className="film-muted">{t('film.look.changeHelp')}</p>
          <PaidButton
            label={
              looking ? t('film.look.changing') : t('film.look.change', { count: tried.length })
            }
            of={of}
            price={lookPrice}
            held={pressing.sending || making || waits !== undefined}
            sending={pressing.sendingKey === lookKey}
            onPay={(credits) => void change(credits)}
          />
          {waits && <p className="film-muted">{t(waits)}</p>}
        </>
      )}
      <p className="film-muted">
        {pictures.some((item) => item.url) && `${t('film.look.keeps')} `}
        {t('film.redo.noteEmpty')}
      </p>
      <PaidButton
        label={t(redrawing ? 'film.look.redrawing' : 'film.look.only')}
        of={of}
        price={sheetPrice}
        held={pressing.sending || making}
        sending={pressing.sendingKey === sheetKey}
        onPay={(credits) => void redraw(credits)}
      />
    </div>
  );
}

/** One change for every scene picture already tried, at one price. */
export function FilmAllScenes({ film, pressing, drafts }: ChangeProps) {
  const { t } = useTranslation();
  const key = 'all';
  const tried = film.scenes.map((scene) => scene.picture).filter((item) => item.tries > 0);
  const making = tried.some((item) => isMadeAgain(film, item));
  const changing = making && pressing.started.has(key);
  // A sheet is offered only before the shoot, which is when the server takes this change too.
  const offered =
    !shootBegan(film) &&
    [...film.characters, ...film.places].some((entry) => entry.picture.retryCredits != null) &&
    tried.some((item) => item.retryCredits != null);
  if (!offered && !changing) return null;

  const common = new Set(tried.map((item) => norm(item.allScenes))).size === 1;
  const text = drafts.values[key] ?? (common ? (tried[0]?.allScenes ?? '') : '');
  const differ = norm(text) ? tried.filter((item) => norm(item.allScenes) !== norm(text)) : [];
  const sum = making || differ.length === 0 ? undefined : sumOf(differ);
  let waits: string | undefined;
  if (!making) {
    if (!norm(text)) waits = 'film.all.empty';
    else if (differ.length === 0) waits = 'film.all.same';
    else if (sum === undefined) waits = 'film.look.notReady';
  }
  const change = async (credits: number) => {
    const taken = await pressing.press({ action: 'LOOK', change: text, credits });
    if (taken) drafts.set(key, undefined);
  };
  let label = t('film.all.changeNone');
  if (changing) label = t('film.all.changing');
  else if (differ.length > 0) label = t('film.all.change', { count: differ.length });
  return (
    <div className="film-redo">
      <h3>{t('film.all.title')}</h3>
      <label htmlFor="film-all">{t('film.all.label')}</label>
      <textarea
        id="film-all"
        className="film-field"
        rows={2}
        maxLength={MAX_LOOK}
        placeholder={t('film.all.example')}
        aria-describedby="film-all-help"
        value={text}
        onChange={(event) => drafts.set(key, event.target.value)}
      />
      <p id="film-all-help" className="film-muted">
        {`${t('film.redo.used', { used: text.length, max: MAX_LOOK })} · ${t('film.all.help')}`}
      </p>
      <PaidButton
        label={label}
        of=""
        price={sum === undefined ? undefined : pressing.itemPrice(key, sum)}
        held={pressing.sending || making || waits !== undefined}
        sending={pressing.sendingKey === key}
        onPay={(credits) => void change(credits)}
      />
      {waits && <p className="film-muted">{t(waits)}</p>}
    </div>
  );
}
