import { ApiError, authHeaders, checkFilmScenes, unwrap, type Film } from '@flow-cortex/api-client';
import { useQueryClient } from '@tanstack/react-query';
import type { TFunction } from 'i18next';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { problemDetailOf } from '../../lib/problemMessage';
import { isBeingChecked, sceneCheck } from './filmModel';
import { CHECK_KEY, PRESS_LIMIT_MS, stamp, type PressProblem, type useFilmPress } from './useFilm';

/** Has the clips of a finished film checked: a free request, which nothing starts but the member. */
export function useSceneCheck(film: Film, pressing: ReturnType<typeof useFilmPress>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  /** The film that was pressed on when the server took the request and found no clip to check. */
  const [empty, setEmpty] = useState<Film>();
  const left = film.checkable > 0 || isBeingChecked(film);
  // The page may still show that film when this is told; once clips are left again it is over.
  if (empty && empty !== film && left) setEmpty(undefined);

  /** Decided once, by the film as it is after the answer. */
  const explain = async (error: unknown): Promise<PressProblem | null> => {
    const message = problemDetailOf(error) ?? t('film.action.failed');
    const fresh = await pressing.read();
    if (error instanceof ApiError && error.status < 500) return { key: CHECK_KEY, message };
    if (!fresh) {
      const lost = stamp(film, CHECK_KEY);
      return { key: CHECK_KEY, message: t('film.action.unknown'), lost };
    }
    const taken = isBeingChecked(fresh) || fresh.checkable === 0;
    return taken ? null : { key: CHECK_KEY, message };
  };

  const ask = async (): Promise<PressProblem | null> => {
    setEmpty(undefined);
    let answer: Film;
    try {
      const options = { ...authHeaders(), signal: AbortSignal.timeout(PRESS_LIMIT_MS) };
      answer = await unwrap(checkFilmScenes(film.id, options));
    } catch (error) {
      return explain(error);
    }
    // A film read meanwhile may be newer; the read below settles it.
    const queryKey = ['films', film.id];
    if (queryClient.getQueryData(queryKey) === film) queryClient.setQueryData(queryKey, answer);
    await pressing.read();
    if (!isBeingChecked(answer) && answer.checkable === 0) setEmpty(film);
    return null;
  };

  return {
    offered: !!film.film && film.checkable > 0,
    /** This request or a press of the page is on its way. */
    held: pressing.sending,
    ask: () => void pressing.check(ask),
    /** The server took the request and found no clip to check. */
    nothing: empty !== undefined && !left,
  };
}

/** The signs of the clips in use, in one sentence for each kind. */
function summary(film: Film, t: TFunction): string {
  const states = film.scenes.filter((scene) => scene.takes.length > 0).map(sceneCheck);
  const count = (state: string | undefined) => states.filter((it) => it === state).length;
  const problems = count('PROBLEM');
  const unknown = count('UNKNOWN');
  const unchecked = count(undefined);
  return [
    t('film.sceneCheck.ended.done'),
    problems > 0 && t('film.sceneCheck.ended.problem', { count: problems }),
    unknown > 0 && t('film.sceneCheck.ended.unknown', { count: unknown }),
    unchecked > 0 && t('film.sceneCheck.ended.unchecked', { count: unchecked }),
    states.every((state) => state === 'CLEAR') && t('film.sceneCheck.ended.clear'),
  ]
    .filter(Boolean)
    .join(' ');
}

/** What is announced: the end of a round of checks this page saw running, once. */
export function useCheckAnnouncement(film: Film): string {
  const { t } = useTranslation();
  const running = isBeingChecked(film);
  const [round, setRound] = useState({ running, text: '' });
  if (round.running !== running) setRound({ running, text: running ? '' : summary(film, t) });
  return round.text;
}
