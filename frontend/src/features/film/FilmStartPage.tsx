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
import { FilmChoice } from './FilmChoice';
import { FRAME_ART, STYLE_ART } from './filmChoiceArt';
import { FilmOwnMusicButton, FilmOwnMusicPanel } from './FilmOwnMusic';
import { FilmReferenceButton, FilmReferencePanel } from './FilmReferencePanel';
import { FilmSavedCharacters } from './FilmSavedCharacters';
import { FilmShelves } from './FilmShelves';
import type { PressProblem } from './useFilm';
import { useFilmMusic } from './useFilmMusic';
import { useFilmReferences, type FilmReferenceFields } from './useFilmReferences';
import './film.css';

const MAX_INPUT = 50_000;
const MAX_ADDRESS_STORY = 4000;
const IDEAS = ['lamp', 'kite', 'bakery', 'robot'] as const;
const STYLES = ['3d', '2d', 'folk', 'live'] as const;
/** Styles whose look nobody has judged enough yet. */
const BETA_STYLES: ReadonlySet<string> = new Set(['folk', 'live']);
/** The frames, each with the name of its text: a colon cannot be part of a text key. */
const FRAMES = [
  ['16:9', 'wide'],
  ['9:16', 'tall'],
] as const;

/** `music` is the upload of the member's own; undefined is not sent at all. */
type GivenFiles = FilmReferenceFields & { readonly music: string | undefined };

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
  } & GivenFiles;
  /** Nobody knows whether it made a film. */
  lost: boolean;
}

/** No answer says whether the film was made. A 503 is the server saying it was not. */
function isLost(error: unknown): boolean {
  return !(error instanceof ApiError) || (error.status >= 500 && error.status !== 503);
}

/** Answers given before the server looks the key up, so they tell nothing of an earlier send. */
const BEFORE_THE_KEY: readonly number[] = [401, 403, 408, 429];

/** The server knows the key and made no film under it. */
function isRefused(error: unknown): boolean {
  return error instanceof ApiError && error.status < 500 && !BEFORE_THE_KEY.includes(error.status);
}

async function send(press: Press, body: Press['body']): Promise<string> {
  try {
    return (await unwrap(createFilm(body as unknown as FilmStart, authHeaders()))).id;
  } catch (error) {
    // Once an answer was lost, a server that is merely away says nothing about that first film.
    press.lost = press.lost ? !isRefused(error) : isLost(error);
    throw error;
  }
}

/**
 * Sends a press, and once more when its answer is lost: the same key gives the first film, so this
 * can neither make nor charge a second one.
 */
async function createOnceMore(press: Press, body = press.body): Promise<string> {
  try {
    return await send(press, body);
  } catch (error) {
    if (!isLost(error)) throw error;
    return await send(press, body);
  }
}

/**
 * What asks for the film of an earlier press. A picture, a saved character, an answer about real
 * people or a music file that was taken back since must make no film any more: without a story the
 * server only looks the key up.
 */
function askFor({ body }: Press, now: GivenFiles): Press['body'] {
  const same =
    JSON.stringify([body.pictures, body.characters, body.realPeople, body.music]) ===
    JSON.stringify([now.pictures, now.characters, now.realPeople, now.music]);
  return same
    ? body
    : { ...body, story: '', pictures: [], characters: [], realPeople: null, music: undefined };
}

/** What a sample hands over; it is taken off the history entry, so a reload starts empty. */
function useHandedSample(): { story: string | undefined; style: unknown; frame: unknown } {
  const { pathname, search, state } = useLocation();
  const navigate = useNavigate();
  const handed = state as { story?: unknown; style?: unknown; frame?: unknown } | null;
  useEffect(() => {
    if (state) navigate({ pathname, search }, { replace: true, state: null });
  }, [state, pathname, search, navigate]);
  return {
    story: typeof handed?.story === 'string' ? handed.story : undefined,
    style: handed?.style,
    frame: handed?.frame,
  };
}

/** The value when the form offers it. */
function known(offered: readonly string[], value: unknown): string | undefined {
  return offered.find((one) => one === value);
}

export function FilmStartPage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [params] = useSearchParams();
  const handed = useHandedSample();
  const [story, setStory] = useState(
    () => handed.story ?? (params.get('story') ?? '').slice(0, MAX_ADDRESS_STORY),
  );
  const [style, setStyle] = useState<string>(() => known(STYLES, handed.style) ?? '3d');
  const [frame, setFrame] = useState<string>(
    () =>
      known(
        FRAMES.map(([value]) => value),
        handed.frame,
      ) ?? '16:9',
  );
  const [sending, setSending] = useState(false);
  const [problem, setProblem] = useState<PressProblem | null>(null);
  const busy = useRef(false);
  /** The last press sent. */
  const sent = useRef<Press>();
  const estimate = useQuery({
    queryKey: ['films', 'estimate'],
    queryFn: () => unwrap(getFilmEstimate(authHeaders())),
  });
  const price = (amount: number) => formatCredits(amount, activeLocale());
  const { expectedCredits, shootSecondCredits } = estimate.data ?? {};
  const references = useFilmReferences(activeLocale());
  const music = useFilmMusic();
  const empty = story.trim() === '';
  const { need } = references;
  const musicOnItsWay = music.file !== null && music.file.id === undefined;
  const waits = empty || need !== null || musicOnItsWay;

  const open = (id: string) => {
    sent.current = undefined;
    void invalidateBalance(queryClient);
    navigate(`/films/${id}`);
  };

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (busy.current || waits) return;
    busy.current = true;
    setSending(true);
    setProblem(null);
    try {
      // Everything the member can set; a press that differs in any of it is a new one.
      const files: GivenFiles = { ...references.fields, music: music.file?.id };
      const form = { story, style, frame, ...files };
      const unchanged = (body: Press['body']) =>
        JSON.stringify({ ...body, ...form }) === JSON.stringify(body);
      const earlier = sent.current;
      // An edited form after a lost answer first asks for the film of the old press.
      if (earlier?.lost && !unchanged(earlier.body)) {
        try {
          open(await createOnceMore(earlier, askFor(earlier, files)));
          return;
        } catch (error) {
          if (earlier.lost) throw error;
          sent.current = undefined;
        }
      }
      if (!sent.current || !unchanged(sent.current.body)) {
        // A press before the price arrived waits for it, so that the ceiling goes with it.
        const known = estimate.data ?? (await estimate.refetch({ cancelRefetch: false })).data;
        const body = {
          requestKey: newUuidV4(),
          ...form,
          note: null,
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
      open(await createOnceMore(sent.current));
    } catch (error) {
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
        {/* Nothing can be taken back once it is on its way: a removal would come too late. */}
        <fieldset className="film-box__given" disabled={sending}>
          <FilmReferencePanel references={references} />
          <FilmOwnMusicPanel music={music} />
        </fieldset>
        <div className="film-box__edge">
          <fieldset
            className="film-box__options"
            disabled={sending}
            aria-label={t('film.start.options')}
          >
            <FilmReferenceButton references={references} />
            <FilmSavedCharacters references={references} />
            <FilmOwnMusicButton music={music} />
            <FilmChoice
              name={t('film.start.styleList')}
              buttonLabel={t('film.start.style', { name: t(`film.styles.${style}`) })}
              buttonText={t(`film.styles.${style}`)}
              value={style}
              onChange={setStyle}
              options={STYLES.map((value) => ({
                value,
                label: t(`film.styles.${value}`),
                art: STYLE_ART[value],
                ...(BETA_STYLES.has(value) ? { badge: t('film.start.beta') } : {}),
              }))}
            />
            <FilmChoice
              name={t('film.start.frameList')}
              buttonLabel={t('film.start.frame', {
                name: t(`film.frames.${frame === '9:16' ? 'tall' : 'wide'}`),
              })}
              buttonText={frame}
              value={frame}
              onChange={setFrame}
              options={FRAMES.map(([value, key]) => ({
                value,
                label: t(`film.frames.${key}`),
                art: FRAME_ART[value],
              }))}
            />
          </fieldset>
          <button
            type="submit"
            className="cortex-btn cortex-btn--primary film-btn"
            aria-disabled={waits || sending}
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
        {need && <strong>{t(`film.references.need.${need}`)}</strong>}
        {musicOnItsWay && <strong>{t('film.music.wait')}</strong>}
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
