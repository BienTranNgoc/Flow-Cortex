import {
  ApiError,
  authHeaders,
  getFilm,
  resumeFilm,
  shootFilm,
  startFilmStoryboard,
  unwrap,
  type Film,
  type FilmOffer,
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

export interface PressProblem {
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
  /** The prices agreed to and refused. */
  readonly stale: readonly number[];
  /** `null` when the server does not know the price. */
  readonly credits: number | null;
  readonly film: string;
  readonly until: number;
}

/** Changes when the film did; its prices are left out, as servers may still differ on them. */
function stamp({ status, spentCredits, progress, offers }: Film): string {
  const { storyboardDone, clipsDone } = progress;
  return [status, spentCredits, storyboardDone, clipsDone, offers[0]?.action].join();
}

function withRefusedPrice(film: Film, refusal: Refusal | null): Film {
  const [offer, ...rest] = film.offers;
  if (!refusal || offer?.credits == null || !refusal.stale.includes(offer.credits)) return film;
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
  const [sending, setSending] = useState(false);
  const [problem, setProblem] = useState<PressProblem | null>(null);
  const [refusal, setRefusal] = useState<Refusal | null>(null);
  const lost = problem?.lost;
  if (lost && lost !== stamp(film)) setProblem(null);
  if (refusal && refusal.film !== stamp(film)) setRefusal(null);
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

  const explain = async (error: unknown, offer: FilmOffer) => {
    const api = error instanceof ApiError ? error : undefined;
    const shown = startProblem(error, undefined, t, activeLocale());
    if (shown.kind === 'credits') {
      setProblem({ message: shown.message, credits: true });
      return;
    }
    if (api && api.status < 500) {
      const refused = api.problem as { code?: unknown; credits?: unknown } | undefined;
      let message = api.problem?.detail ?? t('film.action.failed');
      if (refused?.code === 'FILM_PRICE_CHANGED') {
        const { credits } = refused;
        if (typeof credits === 'number' || credits === null) {
          setRefusal((held) => ({
            stale: [...(held?.stale ?? []), offer.credits as number].filter((it) => it !== credits),
            credits,
            film: stamp(film),
            until: Date.now() + REFUSED_PRICE_MS,
          }));
        }
        message = t(
          credits === null ? 'film.action.priceChangedUnknown' : 'film.action.priceChanged',
        );
      }
      setProblem({ message, unpriced: refused?.credits === null });
      await read();
      return;
    }
    // A film that changed shows what the press did, also when its item failed again.
    const before = stamp(film);
    const fresh = await read();
    if (!fresh) {
      setProblem({ message: t('film.action.unknown'), lost: before });
    } else if (stamp(fresh) === before) {
      setProblem({ message: api?.problem?.detail ?? t('film.action.failed'), lost: before });
    }
  };

  const press = async (offer: FilmOffer) => {
    // `== null`: the server sends null for an unknown price.
    if (busy.current || offer.credits == null) return;
    busy.current = true;
    setSending(true);
    setProblem(null);
    try {
      await queryClient.cancelQueries({ queryKey: filmKey(id) });
      const answer = await unwrap(
        PRESS[offer.action](
          id,
          { credits: offer.credits },
          { ...authHeaders(), signal: AbortSignal.timeout(PRESS_LIMIT_MS) },
        ),
      );
      // A read that began before the answer must not bring the older state back.
      await queryClient.cancelQueries({ queryKey: filmKey(id) });
      queryClient.setQueryData(filmKey(id), answer);
    } catch (error) {
      await explain(error, offer);
    } finally {
      busy.current = false;
      setSending(false);
      void invalidateBalance(queryClient);
    }
  };

  return { press, sending, problem, film: withRefusedPrice(film, refusal) };
}
