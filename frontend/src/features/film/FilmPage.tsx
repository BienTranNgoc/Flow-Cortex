import type { Film } from '@flow-cortex/api-client';
import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState, type SyntheticEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useParams } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { invalidateBalance } from '../credits/useBalance';
import { FilmAssistant } from './FilmAssistant';
import { FilmCost } from './FilmCost';
import { FilmDraftingCard } from './FilmDraftingCard';
import { FilmHeader } from './FilmHeader';
import {
  failedScene,
  failureText,
  filmLang,
  rebuildFailure,
  redoing,
  shotChanging,
  speakerName,
  statusText,
  unsavedCard,
} from './filmModel';
import { FilmPanel } from './FilmPanel';
import { FilmPlayer } from './FilmPlayer';
import { FilmStopNotes } from './FilmStopNotes';
import { FilmStrip } from './FilmStrip';
import { useAssistantColumn, useColumnTop } from './useAssistantColumn';
import { stopOthers } from './useBoardStop';
import { useFilmDrafts } from './useFilmDrafts';
import { useFilmTalk } from './useFilmTalk';
import { isGone, useFilmPress, useFilmQuery, type Press, type RedoNews } from './useFilm';
import './film.css';

/**
 * Starting one video or line stops the others; a muted one neither stops nor is stopped. The lines
 * and the music of the player sound together.
 */
function onlyOneSounds(event: SyntheticEvent<HTMLDivElement>) {
  const started = event.target as HTMLMediaElement;
  if (!started.muted) stopOthers(event.currentTarget, started.closest('.film-player') ?? started);
}

/** What is announced: each status change once, never the status found on opening. */
function useAnnouncement(film: Film) {
  const { t } = useTranslation();
  const failure = film.failureCode ? failureText(film.failureCode, t) : rebuildFailure(film, t);
  const now = [statusText({ ...film, progress: { ...film.progress, clipsDone: 0 } }, t), failure]
    .filter(Boolean)
    .join('. ');
  const [said, setSaid] = useState({ now, text: '' });
  if (said.now !== now) setSaid({ now, text: now });
  return said.text;
}

/** A redo of this page that finished; a new node each time, so that it is read out again. */
function RedoAnnouncement({ film, news }: Readonly<{ film: Film; news: RedoNews | undefined }>) {
  const { t } = useTranslation();
  let text = '';
  if (news) {
    const [kind, id = ''] = news.key.split(':');
    const scene = film.scenes.find((it) => it.id === id || it.lines.some((line) => line.id === id));
    const speaker = kind === 'voice' ? id : scene?.lines.find((line) => line.id === id)?.speakerId;
    const subject = [...film.characters, ...film.places].find((it) => it.id === id);
    const what = kind === 'look' && film.film ? 'tryLook' : kind;
    text = t(`film.redo.${news.failed ? 'notDone' : 'done'}.${what}`, {
      n: scene?.position,
      who: subject?.name ?? speakerName(film, speaker) ?? t('film.panel.narrator'),
    });
  }
  return (
    <div className="visually-hidden" role="status">
      {news && <span key={news.id}>{text}</span>}
    </div>
  );
}

function FilmView({ film, read }: Readonly<{ film: Film; read: () => Promise<Film | undefined> }>) {
  const { t } = useTranslation();
  // `undefined` until the member picks: the page then opens where the film rests.
  const [choice, setChoice] = useState<number | null>();
  const picked = choice === undefined ? failedScene(film) : choice;
  const pressing = useFilmPress(film);
  const drafts = useFilmDrafts();
  // With the price of a refused press, until a read catches up.
  const priced = pressing.film;
  const title = useRef<HTMLHeadingElement>(null);
  const player = useRef<HTMLDivElement>(null);
  const focused = useRef<Element | null>(null);
  const announcement = useAnnouncement(film);
  const queryClient = useQueryClient();
  const done = film.status === 'DONE';
  const onExpired = () => void read();

  // The balance beside the price is read again whenever the film spent or moved on.
  useEffect(() => {
    void invalidateBalance(queryClient);
  }, [queryClient, film.spentCredits, film.status]);

  // A film that becomes done goes to the whole film.
  useEffect(() => {
    if (done) setChoice(undefined);
  }, [done]);

  // A focused button that went away hands the focus to the film's name, not to the page body.
  useEffect(() => {
    const last = focused.current;
    if (last && !last.isConnected && document.activeElement === document.body) {
      title.current?.focus({ preventScroll: true });
    }
  }, [film]);

  const pick = (index: number) => {
    setChoice(film.film && picked === index ? null : index);
    player.current?.scrollIntoView?.({ block: 'nearest' });
  };

  // The scene stays chosen, although the film then no longer rests on it.
  const reshoot = (index: number, sceneId: string, credits: number) => {
    setChoice(index);
    const after = film.scenes[index]?.clip.tries ?? 0;
    void pressing.press({ action: 'RESHOOT', sceneId, after, credits });
  };

  // Once shown, the board stays while a failed item of it is made again.
  const [opened, setOpened] = useState(false);
  const ready = film.status !== 'DRAFTING' && film.scenes.length > 0;
  if (ready && !opened) setOpened(true);
  const board = ready || (opened && film.scenes.length > 0);
  const waiting = board && redoing(film);
  const changing = board && shotChanging(film);

  // The scene stays chosen, although the film may then no longer rest on it.
  const panelPressing = {
    ...pressing,
    press: (press: Press) => {
      setChoice((held) => (held === undefined ? picked : held));
      return pressing.press(press);
    },
  };

  // The talk lives here, above both places the assistant can stand in.
  const talk = useFilmTalk(film, () => void read());
  const column = useAssistantColumn();
  const work = useColumnTop(board && column);
  const assistant = (
    <FilmAssistant film={film} pressing={panelPressing} talk={talk} picked={picked} />
  );

  return (
    <div
      className={film.frame === '9:16' ? 'film-page film-page--upright' : 'film-page'}
      onPlayCapture={onlyOneSounds}
      onFocus={(event) => (focused.current = event.target)}
    >
      <FilmHeader
        film={priced}
        titleRef={title}
        pressing={pressing}
        waiting={waiting}
        changing={changing}
        unsavedCard={unsavedCard(film, drafts.values)?.position}
        onRead={read}
      />
      <p className="visually-hidden" role="status">
        {announcement}
      </p>
      <RedoAnnouncement film={film} news={pressing.news} />
      {pressing.problem && (
        <div role="alert" className="film-note film-note--bad">
          <p>{pressing.problem.message}</p>
          {pressing.problem.credits && (
            <Link to="/billing/topup" className="action-link">
              {t('film.action.addCredits')}
            </Link>
          )}
        </div>
      )}
      {film.leftOut.length > 0 && board && (
        <div className="film-note">
          <p>
            {t('film.page.leftOut')} <span lang={filmLang(film)}>{film.leftOut.join('; ')}</span>
          </p>
        </div>
      )}
      {film.status === 'DRAFTING' && !board ? (
        <FilmDraftingCard film={film} />
      ) : (
        <FilmStopNotes film={priced} />
      )}
      {board && (
        <div ref={work} className={column ? 'film-work film-work--assisted' : 'film-work'}>
          <div className="film-stage">
            <div ref={player} className="film-stage__player">
              <FilmPlayer
                film={film}
                picked={picked}
                onWhole={() => setChoice(null)}
                onExpired={onExpired}
              />
            </div>
            <FilmStrip film={film} selected={picked} onPick={pick} onExpired={onExpired} />
            <FilmCost film={priced} waiting={waiting || changing} />
          </div>
          <FilmPanel
            film={film}
            pressing={panelPressing}
            drafts={drafts}
            onReshoot={reshoot}
            changing={changing}
            selected={picked ?? 0}
            onOpen={pick}
            onExpired={onExpired}
            assistant={column ? undefined : assistant}
          />
          {column && <div className="film-card film-column">{assistant}</div>}
        </div>
      )}
    </div>
  );
}

function FilmById({ id }: Readonly<{ id: string }>) {
  const { t } = useTranslation();
  const query = useFilmQuery(id);
  const read = async () => (await query.refetch()).data;
  // Read so that every poll renders again: «2 minutes ago» ages on an unchanged film.
  void query.dataUpdatedAt;
  if (isGone(query.error)) {
    return (
      <StatusBlock
        kind="empty"
        message={t('film.page.notFound')}
        action={{ label: t('film.page.newFilm'), to: '/films' }}
      />
    );
  }
  if (query.data) return <FilmView film={query.data} read={read} />;
  if (query.isError) {
    return (
      <StatusBlock
        kind="error"
        message={t('film.page.readFailed')}
        action={{ label: t('film.page.retry'), onClick: () => void query.refetch() }}
      />
    );
  }
  return (
    <BusyRegion label={t('film.loading')}>
      <Skeleton shape="card" count={2} />
    </BusyRegion>
  );
}

export function FilmPage() {
  const { id = '' } = useParams();
  return <FilmById key={id} id={id} />;
}
