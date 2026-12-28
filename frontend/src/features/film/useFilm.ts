import {
  ApiError,
  authHeaders,
  getFilm,
  reshootFilmScenes,
  resumeFilm,
  shootFilm,
  startFilmStoryboard,
  unwrap,
  type Film,
  type FilmOffer,
  type FilmScene,
} from '@flow-cortex/api-client';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { activeLocale } from '../../lib/i18n';
import { invalidateBalance } from '../credits/useBalance';
import { startProblem } from '../workflow/startProblem';
import { POLL_MS, pollInterval } from './filmModel';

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

/** A paid press: the film's own offer, or the re-shoot of one failed scene. */
export type Press = FilmOffer | { action: 'RESHOOT'; credits: number; sceneId: string };

function send(id: string, press: Press, credits: number, options: RequestInit) {
  return press.action === 'RESHOOT'
    ? reshootFilmScenes(id, { sceneIds: [press.sceneId], credits }, options)
    : PRESS[press.action](id, { credits }, options);
}

export interface PressProblem {
  /** Set when the press was a re-shoot of one scene. */
  readonly sceneId?: string | undefined;
  readonly message: string;
  readonly credits?: boolean;
  /** Set for a lost answer to the film's stamp before the press: the message goes once it changed. */
  readonly lost?: string;
  /** A refusal that knows no price: the film is read until the member presses again. */
  readonly unpriced?: boolean;
}

const PRESS_LIMIT_MS = 60_000;
/** How long the price of a refusal stands against an older one from a read. */
const REFUSED_PRICE_MS = 60_000;

/** The price a press was refused with. */
interface Refusal {
  /** Set when the press was a re-shoot of one scene. */
  readonly sceneId?: string | undefined;
  /** The prices agreed to and refused. */
  readonly stale: readonly number[];
  /** `null` when the server does not know the price. */
  readonly credits: number | null;
  readonly film: string;
  readonly until: number;
}

/**
 * Changes when what was pressed did; prices are left out, as servers may still differ on them. A
 * re-shoot looks at its own clip only: other scenes move on while it is sent.
 */
function stamp({ status, spentCredits, progress, offers, scenes }: Film, sceneId?: string): string {
  if (sceneId) {
    const clip = scenes.find((scene) => scene.id === sceneId)?.clip;
    return [clip?.state, clip?.failureCode, clip?.retryCredits == null].join();
  }
  const { storyboardDone, clipsDone } = progress;
  return [status, spentCredits, storyboardDone, clipsDone, offers[0]?.action].join();
}

function withRefusedPrice(film: Film, refusal: Refusal | null): Film {
  const [offer, ...rest] = film.offers;
  // A scene's refusal holds that scene's price, not the film's.
  if (!refusal || refusal.sceneId || offer?.credits == null) return film;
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

/** Sends a paid press once. After a lost answer the film is read before anything is called failed. */
export function useFilmPress(film: Film) {
  const { id } = film;
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const busy = useRef(false);
  const [sending, setSending] = useState<Press | null>(null);
  /** The scenes re-shot from this page: their button stays while the clip is made. */
  const [reshot, setReshot] = useState<ReadonlySet<string>>(new Set());
  const [problem, setProblem] = useState<PressProblem | null>(null);
  const [refusal, setRefusal] = useState<Refusal | null>(null);
  const lost = problem?.lost;
  if (lost && lost !== stamp(film, problem.sceneId)) setProblem(null);
  if (refusal && refusal.film !== stamp(film, refusal.sceneId)) setRefusal(null);
  const awaited = lost !== undefined || problem?.unpriced === true;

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

  const explain = async (error: unknown, offer: Press) => {
    const sceneId = offer.action === 'RESHOOT' ? offer.sceneId : undefined;
    const api = error instanceof ApiError ? error : undefined;
    const shown = startProblem(error, undefined, t, activeLocale());
    if (shown.kind === 'credits') {
      setProblem({ sceneId, message: shown.message, credits: true });
      return;
    }
    if (api && api.status < 500) {
      const refused = api.problem as { code?: unknown; credits?: unknown } | undefined;
      let message = api.problem?.detail ?? t('film.action.failed');
      if (refused?.code === 'FILM_PRICE_CHANGED') {
        const { credits } = refused;
        if (typeof credits === 'number' || credits === null) {
          setRefusal((held) => ({
            sceneId,
            stale: [
              ...(held && held.sceneId === sceneId ? held.stale : []),
              offer.credits as number,
            ].filter((it) => it !== credits),
            credits,
            film: stamp(film, sceneId),
            until: Date.now() + REFUSED_PRICE_MS,
          }));
        }
        message = t(
          credits === null ? 'film.action.priceChangedUnknown' : 'film.action.priceChanged',
        );
      }
      setProblem({ sceneId, message, unpriced: refused?.credits === null });
      await read();
      return;
    }
    // A film that changed shows what the press did, also when its item failed again.
    const before = stamp(film, sceneId);
    const fresh = await read();
    if (!fresh) {
      setProblem({ sceneId, message: t('film.action.unknown'), lost: before });
    } else if (stamp(fresh, sceneId) === before) {
      const message = api?.problem?.detail ?? t('film.action.failed');
      setProblem({ sceneId, message, lost: before });
    }
  };

  const press = async (offer: Press) => {
    // `== null`: the server sends null for an unknown price.
    if (busy.current || offer.credits == null) return;
    busy.current = true;
    setSending(offer);
    if (offer.action === 'RESHOOT') setReshot((held) => new Set(held).add(offer.sceneId));
    setProblem(null);
    try {
      await queryClient.cancelQueries({ queryKey: filmKey(id) });
      const answer = await unwrap(
        send(id, offer, offer.credits, {
          ...authHeaders(),
          signal: AbortSignal.timeout(PRESS_LIMIT_MS),
        }),
      );
      // A read that began before the answer must not bring the older state back.
      await queryClient.cancelQueries({ queryKey: filmKey(id) });
      queryClient.setQueryData(filmKey(id), answer);
    } catch (error) {
      await explain(error, offer);
    } finally {
      busy.current = false;
      setSending(null);
      void invalidateBalance(queryClient);
    }
  };

  /** The price of a scene's own re-shoot: `undefined` when not offered, `null` when unknown. */
  const reshootPrice = ({ id: sceneId, clip }: FilmScene): number | null | undefined => {
    if (clip.retryCredits == null) return undefined;
    const refused = refusal?.sceneId === sceneId && refusal.stale.includes(clip.retryCredits);
    return refused ? refusal.credits : clip.retryCredits;
  };

  return {
    press,
    sending: sending !== null,
    sendingScene: sending?.action === 'RESHOOT' ? sending.sceneId : undefined,
    reshot,
    reshootPrice,
    problem,
    film: withRefusedPrice(film, refusal),
  };
}
