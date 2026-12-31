import {
  ApiError,
  authHeaders,
  changeFilmLook,
  changeFilmVoice,
  chooseFilmTake,
  getFilm,
  previewFilmChange,
  rebuildFilm,
  redoFilmItem,
  reshootFilmScenes,
  resumeFilm,
  rewriteFilmCard,
  rewriteFilmLine,
  shootFilm,
  startFilmStoryboard,
  unwrap,
  type Film,
  type FilmOffer,
} from '@flow-cortex/api-client';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useReducer, useRef, useState, type Reducer } from 'react';
import { useTranslation } from 'react-i18next';
import { activeLocale } from '../../lib/i18n';
import { invalidateBalance } from '../credits/useBalance';
import { startProblem } from '../workflow/startProblem';
import {
  cardTextOf,
  isBeingChecked,
  isMaking,
  keyItems,
  newsItems,
  plainText,
  POLL_MS,
  pollInterval,
  takeInUse,
} from './filmModel';

const READ_LIMIT_MS = 30_000;
const filmKey = (id: string) => ['films', id] as const;

export function isGone(error: unknown): boolean {
  return error instanceof ApiError && (error.status === 404 || error.status === 400);
}

export function useFilmQuery(id: string) {
  return useQuery({
    queryKey: filmKey(id),
    // A read that hangs would keep a press waiting for it.
    queryFn: () =>
      unwrap(getFilm(id, { ...authHeaders(), signal: AbortSignal.timeout(READ_LIMIT_MS) })),
    refetchInterval: (query) =>
      query.state.data && !isGone(query.state.error) ? pollInterval(query.state.data) : false,
    // A failed first read is asked again only by the member.
    refetchOnWindowFocus: (query) => query.state.data !== undefined,
    refetchOnReconnect: (query) => query.state.data !== undefined,
  });
}

const PRESS = {
  STORYBOARD: startFilmStoryboard,
  SHOOT: shootFilm,
  RESUME: resumeFilm,
} as const;

/** A press on one item, on all lines of one speaker or on the pictures a change reaches. */
export type ItemPress =
  | {
      action: 'RESHOOT';
      credits: number;
      sceneId: string;
      /** The number of tries the member saw. */
      after: number;
      /** The direction of the new clip of a shot scene. */
      note?: string;
      /** The preview the new clip opens on. */
      preview?: string;
    }
  /** A change tried on the picture of a shot scene; `after` counts the tries of that picture. */
  | { action: 'TRY'; credits: number; sceneId: string; after: number; change: string }
  /** A made clip put in use, for nothing. */
  | { action: 'USE'; credits: 0; sceneId: string; takeId: string }
  /** Other words for a card, for nothing. */
  | { action: 'CARD'; credits: 0; sceneId: string; text: string }
  | {
      action: 'REDO';
      credits: number;
      kind: 'PICTURE' | 'LINE' | 'CHARACTER' | 'PLACE';
      itemId: string;
      /** The number of tries the member saw. */
      after: number;
      note?: string;
    }
  | { action: 'WORDS'; credits: number; itemId: string; after: number; words: string }
  | { action: 'VOICE'; credits: number; who: string; voice: string }
  /** The look of a subject, or without one a change for all scenes. */
  | { action: 'LOOK'; credits: number; change: string; subjectId?: string; after?: number };

/** A paid press: the film's own offer, or one of an item. */
export type Press = FilmOffer | ItemPress;

const TAKE_KEY = 'take:';
const CARD_KEY = 'card:';
/** The check of the clips, which is no press of the film or an item. */
export const CHECK_KEY = 'check';

/** A free press makes nothing: it is done with its answer. */
function isFree(press: Press) {
  return press.action === 'USE' || press.action === 'CARD';
}

/** What a press works on, as `keyItems` reads it; `undefined` for the film's own offer. */
function pressKey(press: Press): string | undefined {
  switch (press.action) {
    case 'RESHOOT':
      return `${press.preview ? 'apply' : 'clip'}:${press.sceneId}`;
    case 'TRY':
      return `try:${press.sceneId}`;
    case 'USE':
      return `${TAKE_KEY}${press.sceneId}`;
    case 'CARD':
      return `${CARD_KEY}${press.sceneId}`;
    case 'REDO': {
      const { kind, itemId } = press;
      if (kind === 'PICTURE' || kind === 'LINE') return `${kind.toLowerCase()}:${itemId}`;
      return `sheet:${itemId}`;
    }
    case 'LOOK':
      return press.subjectId ? `look:${press.subjectId}` : 'all';
    case 'WORDS':
      return `line:${press.itemId}`;
    case 'VOICE':
      return `voice:${press.who}`;
    default:
      return undefined;
  }
}

async function send(film: Film, press: Press, credits: number, options: RequestInit) {
  const { id } = film;
  switch (press.action) {
    case 'REBUILD':
      return rebuildFilm(id, { after: film.rebuild?.after ?? 0, credits }, options);
    case 'RESHOOT': {
      const { sceneId, after, note, preview } = press;
      const more = { ...(note !== undefined && { note }), ...(preview && { preview }) };
      return reshootFilmScenes(id, { scenes: [{ sceneId, after, ...more }], credits }, options);
    }
    case 'TRY': {
      const { sceneId, change, after } = press;
      return previewFilmChange(id, sceneId, { change, after, credits }, options);
    }
    case 'USE':
      return chooseFilmTake(id, press.sceneId, { takeId: press.takeId }, options);
    case 'CARD':
      return rewriteFilmCard(id, press.sceneId, { text: press.text }, options);
    case 'REDO': {
      const { itemId, kind, note, after } = press;
      const body = { kind, ...(note !== undefined && { note }), after, credits };
      return redoFilmItem(id, itemId, body, options);
    }
    case 'WORDS': {
      const body = { words: press.words, after: press.after, credits };
      return rewriteFilmLine(id, press.itemId, body, options);
    }
    case 'LOOK': {
      const { change, subjectId, after } = press;
      const body = { change, ...(subjectId !== undefined && { subjectId, after }), credits };
      return changeFilmLook(id, body, options);
    }
    case 'VOICE':
      return changeFilmVoice(id, press.who, { voice: press.voice, credits }, options);
    default:
      return PRESS[press.action](id, { credits }, options);
  }
}

export interface PressProblem {
  /** Set when the press was of one item. */
  readonly key?: string | undefined;
  readonly message: string;
  readonly credits?: boolean;
  /** Set for a lost answer to the film's stamp before the press: the message goes once it changed. */
  readonly lost?: string;
  /** A refusal that knows no price: the film is read until the member presses again. */
  readonly unpriced?: boolean;
}

export const PRESS_LIMIT_MS = 60_000;
/** How long the price of a refusal stands against an older one from a read. */
const REFUSED_PRICE_MS = 60_000;

/** The price a press was refused with. */
interface Refusal {
  /** Set when the press was of one item. */
  readonly key?: string | undefined;
  /** The prices agreed to and refused. */
  readonly stale: readonly number[];
  /** `null` when the server does not know the price. */
  readonly credits: number | null;
  readonly film: string;
  readonly until: number;
}

/**
 * Changes when what was pressed did; prices are left out, as servers may still differ on them. A
 * press of an item looks at that item only: others move on while it is sent.
 */
export function stamp(film: Film, key?: string): string {
  if (key === CHECK_KEY) return [film.checkable, isBeingChecked(film)].join();
  if (key?.startsWith(TAKE_KEY)) return takeInUse(film, key.slice(TAKE_KEY.length)) ?? '';
  if (key?.startsWith(CARD_KEY)) return cardTextOf(film, key.slice(CARD_KEY.length)) ?? '';
  if (key) {
    return keyItems(film, key)
      .map((item) => [item.state, item.tries, item.failureCode, item.retryCredits == null].join())
      .join(';');
  }
  const { status, spentCredits, progress, offers, rebuild } = film;
  const { storyboardDone, clipsDone } = progress;
  const board = [status, spentCredits, storyboardDone, clipsDone, offers[0]?.action];
  // Another clip in use changes what a rebuild would make.
  const used = film.scenes.map((scene) => takeInUse(film, scene.id));
  return [...board, rebuild?.after, rebuild?.failureCode, ...used].join();
}

/** Whether the items of `key` in `fresh` show a try that `before` did not have, or one to come. */
function wasTaken(before: Film, fresh: Film, key: string): boolean {
  const tries = keyItems(before, key).map((item) => item.tries);
  return keyItems(fresh, key).some(
    (item, index) => isMaking(item) || item.tries > (tries[index] ?? 0),
  );
}

function withRefusedPrice(film: Film, refusal: Refusal | null): Film {
  const [offer, ...rest] = film.offers;
  // An item's refusal holds that item's price, not the film's.
  if (!refusal || refusal.key || offer?.credits == null) return film;
  if (!refusal.stale.includes(offer.credits)) return film;
  return {
    ...film,
    // The server sends `null` for an unknown price; the generated types only say `undefined`.
    offers: [{ ...offer, credits: refusal.credits as number }, ...rest],
    // The parts of the old price would not add up to the new one.
    shootClipCredits: null as never,
    shootFinishCredits: null as never,
  };
}

/** A redo started on this page that has finished. */
export interface RedoNews {
  /** Grows, so that two equal ones are both announced. */
  readonly id: number;
  readonly key: string;
  readonly failed: boolean;
}

/** Sends a paid press once. After a lost answer the film is read before anything is called failed. */
export function useFilmPress(film: Film) {
  const { id } = film;
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const busy = useRef(false);
  const [sending, setSending] = useState<Press | null>(null);
  const [checking, setChecking] = useState(false);
  /** The items pressed from this page: their button stays while they are made. */
  const [started, setStarted] = useState<ReadonlySet<string>>(new Set());
  /** The redos to announce once finished, with the tries of their items before the press. */
  const watched = useRef(new Map<string, number[]>());
  const [news, tell] = useReducer<Reducer<RedoNews | undefined, readonly [string, boolean]>>(
    (last, [key, failed]) => ({ id: (last?.id ?? 0) + 1, key, failed }),
    undefined,
  );
  const [problem, setProblem] = useState<PressProblem | null>(null);
  const [refusal, setRefusal] = useState<Refusal | null>(null);
  const lost = problem?.lost;
  if (lost && lost !== stamp(film, problem.key)) setProblem(null);
  if (refusal && refusal.film !== stamp(film, refusal.key)) setRefusal(null);
  const awaited = lost !== undefined || problem?.unpriced === true;

  useEffect(() => {
    for (const [key, before] of watched.current) {
      const items = newsItems(film, key);
      const tried = items.filter((item, index) => item.tries > (before[index] ?? 0));
      // A picture never tried is drawn anyway, after its sources.
      const making = items.some((item) => item.tries > 0 && isMaking(item));
      if (tried.length === 0 || making) continue;
      watched.current.delete(key);
      // Its button must not name this press while a later change of another kind is made.
      setStarted((held) => new Set([...held].filter((it) => it !== key)));
      const failed = tried.some((item) => item.failureCode);
      tell([key, failed]);
    }
  }, [film]);

  // A film at rest is not read by itself, but these messages and a held price wait for a read.
  useEffect(() => {
    if (!awaited && !refusal) return;
    const tick = async () => {
      const ended = refusal !== null && Date.now() >= refusal.until;
      const current = queryClient.getQueryData<Film>(filmKey(id));
      if (ended || (awaited && current && pollInterval(current) === false)) {
        await queryClient.refetchQueries({ queryKey: filmKey(id) }, { cancelRefetch: false });
      }
      if (ended) setRefusal((held) => (held === refusal ? null : held));
    };
    const timer = setInterval(() => void tick(), POLL_MS);
    return () => clearInterval(timer);
  }, [awaited, refusal, id, queryClient]);

  /** The film as read now, or `undefined` when it could not be read. */
  const read = async () => {
    const reads = () => queryClient.getQueryState(filmKey(id))?.dataUpdateCount ?? 0;
    const before = reads();
    await queryClient.refetchQueries({ queryKey: filmKey(id) });
    return reads() > before ? queryClient.getQueryData<Film>(filmKey(id)) : undefined;
  };

  /** Says why a press got no film back; `true` when the server took it all the same. */
  const explain = async (error: unknown, offer: Press): Promise<boolean> => {
    const key = pressKey(offer);
    const forget = () => {
      if (key) watched.current.delete(key);
    };
    const api = error instanceof ApiError ? error : undefined;
    const shown = startProblem(error, undefined, t, activeLocale());
    if (shown.kind === 'credits') {
      forget();
      setProblem({ key, message: shown.message, credits: true });
      return false;
    }
    if (api && api.status < 500) {
      forget();
      const refused = api.problem as { code?: unknown; credits?: unknown } | undefined;
      let message = api.problem?.detail ?? t('film.action.failed');
      if (refused?.code === 'FILM_PRICE_CHANGED') {
        const { credits } = refused;
        if (typeof credits === 'number' || credits === null) {
          setRefusal((held) => ({
            key,
            stale: [
              ...(held && held.key === key ? held.stale : []),
              offer.credits as number,
            ].filter((it) => it !== credits),
            credits,
            film: stamp(film, key),
            until: Date.now() + REFUSED_PRICE_MS,
          }));
        }
        message = t(
          credits === null ? 'film.action.priceChangedUnknown' : 'film.action.priceChanged',
        );
      }
      setProblem({ key, message, unpriced: refused?.credits === null });
      await read();
      return false;
    }
    // A film that changed shows what the press did, also when its item failed again.
    const before = stamp(film, key);
    const fresh = await read();
    if (!fresh) {
      setProblem({ key, message: t('film.action.unknown'), lost: before });
      return false;
    }
    if (stamp(fresh, key) === before) {
      forget();
      const message = api?.problem?.detail ?? t('film.action.failed');
      setProblem({ key, message, lost: before });
      return false;
    }
    if (key && (offer.action === 'USE' || offer.action === 'CARD')) {
      const done =
        offer.action === 'USE'
          ? takeInUse(fresh, offer.sceneId) === offer.takeId
          : cardTextOf(fresh, offer.sceneId) === plainText(offer.text);
      if (done) tell([key, false]);
      else if (offer.action === 'CARD') setProblem({ key, message: t('film.action.unknown') });
      return done;
    }
    const taken = key !== undefined && wasTaken(film, fresh, key);
    if (!taken) forget();
    return taken;
  };

  /** `true` once the server took the press. */
  const press = async (offer: Press): Promise<boolean> => {
    // An answer is stored a moment before the page shows it: a press in between was decided on the film before.
    const outdated = queryClient.getQueryData(filmKey(id)) !== film;
    // `== null`: the server sends null for an unknown price.
    if (busy.current || outdated || offer.credits == null) return false;
    busy.current = true;
    setSending(offer);
    const key = pressKey(offer);
    if (key) setStarted((held) => new Set(held).add(key));
    // The first clip of a scene is not announced, and what a free press did at once.
    const first = offer.action === 'RESHOOT' && !takeInUse(film, offer.sceneId);
    if (key && !first && !isFree(offer)) {
      const tries = newsItems(film, key).map((item) => item.tries);
      watched.current.set(key, tries);
    }
    setProblem(null);
    try {
      await queryClient.cancelQueries({ queryKey: filmKey(id) });
      const answer = await unwrap(
        send(film, offer, offer.credits, {
          ...authHeaders(),
          signal: AbortSignal.timeout(PRESS_LIMIT_MS),
        }),
      );
      // A read that began before the answer must not bring the older state back.
      await queryClient.cancelQueries({ queryKey: filmKey(id) });
      queryClient.setQueryData(filmKey(id), answer);
      if (key && isFree(offer)) tell([key, false]);
      return true;
    } catch (error) {
      return await explain(error, offer);
    } finally {
      busy.current = false;
      setSending(null);
      void invalidateBalance(queryClient);
    }
  };

  /**
   * Runs the check of the clips, which answers what went wrong. No press is sent meanwhile, nor the
   * check while one is: the answers of two at once would put older films over each other.
   */
  const check = async (ask: () => Promise<PressProblem | null>) => {
    if (busy.current) return;
    busy.current = true;
    setChecking(true);
    setProblem(null);
    try {
      setProblem(await ask());
    } finally {
      busy.current = false;
      setChecking(false);
    }
  };

  /** The price on an item's button: `undefined` when not offered, `null` when unknown. */
  const itemPrice = (key: string, price: number | null | undefined): number | null | undefined => {
    if (price == null) return undefined;
    const refused = refusal?.key === key && refusal.stale.includes(price);
    return refused ? refusal.credits : price;
  };

  const pressedKey = sending ? pressKey(sending) : undefined;
  return {
    press,
    check,
    read,
    sending: sending !== null || checking,
    sendingKey: checking ? CHECK_KEY : pressedKey,
    started,
    itemPrice,
    news,
    problem,
    film: withRefusedPrice(film, refusal),
  };
}
