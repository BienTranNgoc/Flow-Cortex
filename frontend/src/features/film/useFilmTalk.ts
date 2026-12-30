import {
  accountIdOf,
  ApiError,
  askFilmAssistant,
  authHeaders,
  unwrap,
  useAuthToken,
  type Film,
} from '@flow-cortex/api-client';
import { formatDateTime } from '@flow-cortex/i18n';
import type { TFunction } from 'i18next';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { activeLocale } from '../../lib/i18n';
import { problemDetailOf } from '../../lib/problemMessage';
import { seenProposal } from './filmProposals';
import { keepFilmTalk, readFilmTalk, type Asked, type TalkEntry } from './filmTalk';

const ASK_LIMIT_MS = 30_000;
const MAX_EARLIER = 8;
const MAX_TURN = 300;

/** How the time a limit opens again is written: a minute's to the second, a day's with its date. */
const REOPENS: Readonly<Record<string, readonly [string, Intl.DateTimeFormatOptions]>> = {
  FILM_ASKS_PER_MINUTE: ['film.assistant.perMinute', { timeStyle: 'medium' }],
  FILM_ASKS_PER_DAY: ['film.assistant.perDay', { dateStyle: 'short', timeStyle: 'short' }],
};

function explain(error: unknown, t: TFunction): string {
  if (!(error instanceof ApiError) || error.status >= 500) return t('film.assistant.failed');
  const { code, limit, reopensAt } = (error.problem ?? {}) as Record<string, unknown>;
  const reopens = REOPENS[String(code)];
  if (reopens && typeof reopensAt === 'string' && !Number.isNaN(Date.parse(reopensAt))) {
    const [sentence, style] = reopens;
    return t(sentence, { limit, time: formatDateTime(reopensAt, activeLocale(), style) });
  }
  return problemDetailOf(error) ?? t('film.assistant.failed');
}

/** The words of the turns before a question, and nothing but the words. */
function earlierTurns(entries: readonly TalkEntry[]) {
  return entries.slice(-MAX_EARLIER).map(({ mine, text }) => ({
    mine,
    text: [...text].slice(0, MAX_TURN).join(''),
  }));
}

/**
 * The talk with the assistant about a film: one question at a time, never asked again by itself. A
 * question without an answer stays the last entry, also over a reload, until it is asked again.
 */
export function useFilmTalk(film: Film, onGone: () => void) {
  const { t } = useTranslation();
  const filmId = film.id;
  /** The film on the page when an answer comes. */
  const latest = useRef(film);
  latest.current = film;
  const account = accountIdOf(useAuthToken());
  const [talk, setTalk] = useState(() => ({ account, entries: readFilmTalk(account, filmId) }));
  const [question, setQuestion] = useState('');
  const [running, setRunning] = useState(false);
  const [problem, setProblem] = useState<string>();
  /** The question on its way; its answer counts only while the same account is on the page. */
  const current = useRef<Asked | null>(null);
  if (talk.account !== account) {
    setTalk({ account, entries: readFilmTalk(account, filmId) });
    setQuestion('');
    setRunning(false);
    setProblem(undefined);
  }
  useEffect(
    () => () => {
      current.current = null;
    },
    [account],
  );

  const keep = (entries: readonly TalkEntry[]) => {
    const kept = keepFilmTalk(account, filmId, entries);
    setTalk({ account, entries: kept });
    return kept;
  };

  const send = async (before: readonly TalkEntry[], asked: Asked) => {
    const mine = { ...asked };
    current.current = mine;
    setRunning(true);
    setProblem(undefined);
    const entries = keep([...before, mine]);
    try {
      const { reply, proposals, dropped } = await unwrap(
        askFilmAssistant(
          filmId,
          {
            question: mine.text,
            ...(mine.sceneId !== undefined && { sceneId: mine.sceneId }),
            earlier: earlierTurns(before),
          },
          { ...authHeaders(), signal: AbortSignal.timeout(ASK_LIMIT_MS) },
        ),
      );
      if (current.current !== mine) return;
      const seen = proposals.map((it) => ({ ...seenProposal(film, latest.current, it) }));
      keep([...entries, { id: mine.id + 1, mine: false, text: reply, proposals: seen, dropped }]);
    } catch (error) {
      if (current.current !== mine) return;
      setProblem(explain(error, t));
      if (error instanceof ApiError && error.status === 404) onGone();
    }
    current.current = null;
    setRunning(false);
  };

  const last = talk.entries.at(-1);
  return {
    entries: talk.entries,
    question,
    setQuestion,
    running,
    /** The last question has no answer yet and none is on its way. */
    unanswered: !running && last?.mine === true,
    /** Why it has none, when that is known. */
    problem,
    ask: (sceneId: string | undefined) => {
      const text = question.trim();
      if (!text || current.current) return;
      setQuestion('');
      const id = (last?.id ?? 0) + 1;
      void send(talk.entries, { id, mine: true, text, ...(sceneId !== undefined && { sceneId }) });
    },
    askAgain: () => {
      if (last?.mine && !current.current) void send(talk.entries.slice(0, -1), last);
    },
  };
}

export type FilmTalk = ReturnType<typeof useFilmTalk>;
