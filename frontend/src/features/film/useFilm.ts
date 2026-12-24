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
import { useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { activeLocale } from '../../lib/i18n';
import { invalidateBalance } from '../credits/useBalance';
import { startProblem } from '../workflow/startProblem';
import { pollInterval } from './filmModel';

const filmKey = (id: string) => ['films', id] as const;

export function isGone(error: unknown): boolean {
  return error instanceof ApiError && (error.status === 404 || error.status === 400);
}

export function useFilmQuery(id: string) {
  return useQuery({
    queryKey: filmKey(id),
    queryFn: () => unwrap(getFilm(id, authHeaders())),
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
}

/** Sends a paid press once. After a lost answer the film is read before anything is called failed. */
export function useFilmPress(id: string) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const busy = useRef(false);
  const [sending, setSending] = useState(false);
  const [problem, setProblem] = useState<PressProblem | null>(null);
  const read = async () => {
    await queryClient.refetchQueries({ queryKey: filmKey(id) });
    return queryClient.getQueryData<Film>(filmKey(id));
  };

  const explain = async (error: unknown, offer: FilmOffer) => {
    const api = error instanceof ApiError ? error : undefined;
    const shown = startProblem(error, undefined, t, activeLocale());
    if (shown.kind === 'credits') {
      setProblem({ message: shown.message, credits: true });
      return;
    }
    if (api && api.status < 500) {
      const code = (api.problem as { code?: unknown } | undefined)?.code;
      setProblem({
        message:
          code === 'FILM_PRICE_CHANGED'
            ? t('film.action.priceChanged')
            : (api.problem?.detail ?? t('film.action.failed')),
      });
      await read();
      return;
    }
    const fresh = await read();
    if (!fresh || fresh.offers.some((it) => it.action === offer.action)) {
      setProblem({ message: api?.problem?.detail ?? t('film.action.failed') });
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
      const film = await unwrap(PRESS[offer.action](id, { credits: offer.credits }, authHeaders()));
      // A read that began before the answer must not bring the older state back.
      await queryClient.cancelQueries({ queryKey: filmKey(id) });
      queryClient.setQueryData(filmKey(id), film);
    } catch (error) {
      await explain(error, offer);
    } finally {
      busy.current = false;
      setSending(false);
      void invalidateBalance(queryClient);
    }
  };

  return { press, sending, problem };
}
