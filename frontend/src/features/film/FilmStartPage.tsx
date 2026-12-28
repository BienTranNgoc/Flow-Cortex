import {
  ApiError,
  authHeaders,
  createFilm,
  getFilmEstimate,
  unwrap,
  type FilmStart,
} from '@flow-cortex/api-client';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router-dom';
import { activeLocale } from '../../lib/i18n';
import { formatCredits } from '../credits/formatCredits';
import { invalidateBalance } from '../credits/useBalance';
import { newUuidV4 } from '../support/uuid';
import { startProblem } from '../workflow/startProblem';
import { FilmShelves } from './FilmShelves';
import type { PressProblem } from './useFilm';
import './film.css';

const MAX_INPUT = 50_000;
const MAX_ADDRESS_STORY = 4000;
const IDEAS = ['lamp', 'kite', 'bakery', 'robot'] as const;

interface Press {
  body: {
    requestKey: string;
    story: string;
    note: null;
    style: string;
    frame: string;
    wishedSecondsMin: null;
    wishedSecondsMax: null;
    ceilingCredits: number | null;
  };
  lost: boolean;
}

/** No answer says whether the film was made. A 503 is the server saying it was not. */
function isLost(error: unknown): boolean {
  return !(error instanceof ApiError) || (error.status >= 500 && error.status !== 503);
}

/**
 * Sends a press, and once more when its answer is lost: the same key gives the first film, so this
 * can neither make nor charge a second one.
 */
async function createOnceMore(body: Press['body']): Promise<string> {
  const send = () => unwrap(createFilm(body as unknown as FilmStart, authHeaders()));
  try {
    return (await send()).id;
  } catch (error) {
    if (!isLost(error)) throw error;
    return (await send()).id;
  }
}

/** The story a sample hands over; it is taken off the history entry, so a reload starts empty. */
function useHandedStory(): string | undefined {
  const { pathname, search, state } = useLocation();
  const navigate = useNavigate();
  const story = (state as { story?: unknown } | null)?.story;
  useEffect(() => {
    if (state) navigate({ pathname, search }, { replace: true, state: null });
  }, [state, pathname, search, navigate]);
  return typeof story === 'string' ? story : undefined;
}

export function FilmStartPage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [params] = useSearchParams();
  const handed = useHandedStory();
  const [story, setStory] = useState(
    () => handed ?? (params.get('story') ?? '').slice(0, MAX_ADDRESS_STORY),
  );
  const [sending, setSending] = useState(false);
  const [problem, setProblem] = useState<PressProblem | null>(null);
  const busy = useRef(false);
  /** The last press sent; `lost` while nobody knows whether it made a film. */
  const sent = useRef<Press>();
  const estimate = useQuery({
    queryKey: ['films', 'estimate'],
    queryFn: () => unwrap(getFilmEstimate(authHeaders())),
  });
  const price = (amount: number) => formatCredits(amount, activeLocale());
  const { expectedCredits, shootSecondCredits } = estimate.data ?? {};
  const empty = story.trim() === '';

  const open = (id: string) => {
    sent.current = undefined;
    void invalidateBalance(queryClient);
    navigate(`/films/${id}`);
  };

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (busy.current || empty) return;
    busy.current = true;
    setSending(true);
    setProblem(null);
    try {
      const earlier = sent.current;
      // An edited story after a lost answer first asks for the film of the old press.
      if (earlier?.lost && earlier.body.story !== story) {
        try {
          open(await createOnceMore(earlier.body));
          return;
        } catch (error) {
          if (isLost(error)) throw error;
          sent.current = undefined;
        }
      }
      if (sent.current?.body.story !== story) {
        // A press before the price arrived waits for it, so that the ceiling goes with it.
        const known = estimate.data ?? (await estimate.refetch({ cancelRefetch: false })).data;
        const body = {
          requestKey: newUuidV4(),
          story,
          note: null,
          style: '3d',
          frame: '16:9',
          wishedSecondsMin: null,
          wishedSecondsMax: null,
          ceilingCredits: known?.highestCredits ?? null,
        };
        // Counted as the server counts: every field that is sent.
        const over = JSON.stringify(body).length - MAX_INPUT;
        if (over > 0) {
          setProblem({ message: t('film.start.tooLong', { count: over }) });
          return;
        }
        sent.current = { body, lost: false };
      }
      open(await createOnceMore(sent.current.body));
    } catch (error) {
      if (sent.current) sent.current.lost = isLost(error);
      const shown = startProblem(error, undefined, t, activeLocale());
      const api = error instanceof ApiError ? error : undefined;
      if (shown.kind === 'credits') {
        setProblem({ message: shown.message, credits: true });
      } else {
        setProblem({
          message: (!isLost(error) && api?.problem?.detail) || t('film.start.lost'),
        });
      }
    } finally {
      busy.current = false;
      setSending(false);
    }
  };

  return (
    <div className="film-start">
      <h1 tabIndex={-1}>{t('film.start.title')}</h1>
      <p className="film-muted">{t('film.start.lede')}</p>
      <form className="film-box" onSubmit={(event) => void submit(event)}>
        <label className="visually-hidden" htmlFor="film-story">
          {t('film.start.story')}
        </label>
        <textarea
          id="film-story"
          value={story}
          placeholder={t('film.start.placeholder')}
          onChange={(event) => setStory(event.target.value)}
        />
        <div className="film-box__edge">
          <ul className="film-box__options" aria-label={t('film.start.options')}>
            <li className="film-chip">{t('film.start.style')}</li>
            <li className="film-chip">{t('film.start.frame')}</li>
          </ul>
          <button
            type="submit"
            className="cortex-btn cortex-btn--primary film-btn"
            aria-disabled={empty || sending}
            aria-busy={sending}
            aria-describedby="film-start-why"
          >
            {t('film.start.submit')}
            {expectedCredits != null && (
              <span className="film-btn__price">
                {t('film.action.points', { price: price(expectedCredits) })}
              </span>
            )}
          </button>
        </div>
      </form>
      <div id="film-start-why" className="film-why">
        {empty && <strong>{t('film.start.needStory')}</strong>}
        {expectedCredits != null && (
          <span>{t('film.start.boardPrice', { price: price(expectedCredits) })}</span>
        )}
        {shootSecondCredits != null && (
          <span>{t('film.start.secondPrice', { price: price(shootSecondCredits) })}</span>
        )}
        <span>{t('film.start.provider')}</span>
      </div>
      <p className="visually-hidden" role="status">
        {sending ? t('film.start.sending') : ''}
      </p>
      {problem && (
        <div role="alert" className="film-note film-note--bad">
          <p>{problem.message}</p>
          {problem.credits && (
            <Link to="/billing/topup" className="action-link">
              {t('film.action.addCredits')}
            </Link>
          )}
        </div>
      )}
      <div className="film-ideas" role="group" aria-label={t('film.start.examples')}>
        {IDEAS.map((idea) => (
          <button key={idea} type="button" onClick={() => setStory(t(`film.ideas.${idea}.story`))}>
            <strong>{t(`film.ideas.${idea}.title`)}</strong>
            <span>{t(`film.ideas.${idea}.story`)}</span>
          </button>
        ))}
      </div>
      <FilmShelves />
    </div>
  );
}
