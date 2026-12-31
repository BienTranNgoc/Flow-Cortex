import type { Film, FilmLine, FilmScene } from '@flow-cortex/api-client';
import {
  useCallback,
  useEffect,
  useRef,
  useState,
  type MutableRefObject,
  type ReactNode,
  type RefObject,
} from 'react';
import { useTranslation } from 'react-i18next';
import { FilmBoardMusic } from './FilmBoardMusic';
import { captionAt } from './filmCaptions';
import { FilmControls } from './FilmControls';
import {
  boardTimes,
  filmLang,
  lineAt,
  samePlace,
  sceneAt,
  speakerName,
  takeInUse,
} from './filmModel';
import { FilmPicture } from './FilmPicture';
import { useBoardClock, type BoardCue } from './useBoardClock';
import { useBoardStop } from './useBoardStop';
import { useStableUrl } from './useStableUrl';

interface VideoScreenProps {
  readonly url: string;
  /** Shown before the video plays. */
  readonly posterUrl: string | null | undefined;
  readonly label: string;
  readonly seconds: number;
  readonly onExpired: () => void;
  readonly extra?: ReactNode;
}

function VideoScreen({ url, posterUrl, label, seconds, onExpired, extra }: VideoScreenProps) {
  const video = useRef<HTMLVideoElement>(null);
  const { src, renew } = useStableUrl(url, onExpired);
  const poster = useStableUrl(posterUrl).src;
  const [playing, setPlaying] = useState(false);
  const [muted, setMuted] = useState(false);
  const [time, setTime] = useState(0);
  const [duration, setDuration] = useState(seconds);
  const toggle = () => {
    const element = video.current;
    if (!element) return;
    if (element.paused) void element.play()?.catch(() => setPlaying(false));
    else element.pause();
  };
  return (
    <>
      <div className="film-screen">
        <video
          ref={video}
          src={src}
          {...(poster ? { poster } : {})}
          aria-label={label}
          muted={muted}
          playsInline
          preload="metadata"
          onClick={toggle}
          onPlay={() => setPlaying(true)}
          onPause={() => setPlaying(false)}
          onTimeUpdate={(event) => setTime(event.currentTarget.currentTime)}
          onLoadedMetadata={(event) => {
            const length = event.currentTarget.duration;
            if (Number.isFinite(length)) setDuration(length);
          }}
          onError={renew}
        />
      </div>
      <FilmControls
        playing={playing}
        muted={muted}
        time={time}
        length={duration}
        onToggle={toggle}
        onMute={() => setMuted((value) => !value)}
        onSeek={(target) => {
          if (video.current) video.current.currentTime = target;
          setTime(target);
        }}
      >
        {extra}
      </FilmControls>
    </>
  );
}

interface BoardSoundProps {
  readonly audio: RefObject<HTMLAudioElement>;
  /** Set once the sound is over: played again it would start from its beginning. */
  readonly over: MutableRefObject<boolean>;
  readonly line: FilmLine;
  /** Where in the line the sound starts: past its beginning only when the board was moved there. */
  readonly offset: number;
  readonly cue: BoardCue;
  readonly playing: boolean;
  readonly muted: boolean;
  readonly onExpired: () => void;
}

/** The sound of the line shown, played while the board plays. */
function BoardSound(props: BoardSoundProps) {
  const { audio, over, line, offset, cue, playing, muted, onExpired } = props;
  const { src, renew } = useStableUrl(line.sound.url, onExpired);
  useEffect(() => {
    over.current = false;
    if (audio.current) audio.current.currentTime = offset;
  }, [audio, over, offset, cue, src]);
  useEffect(() => {
    const element = audio.current;
    if (!element) return;
    if (playing && !over.current) void element.play()?.catch(() => {});
    else if (!element.paused) element.pause();
  }, [audio, over, playing, cue, src]);
  if (!src) return null;
  return (
    <audio
      ref={audio}
      src={src}
      muted={muted}
      onLoadedMetadata={(event) => {
        // Some browsers forget a position set before the sound was loaded.
        const element = event.currentTarget;
        if (element.currentTime < offset) element.currentTime = offset;
      }}
      onEnded={() => (over.current = true)}
      onError={renew}
    />
  );
}

/** A line with who says it. A name is a word of the film, the word for the narrator is the page's. */
function Said({
  film,
  speaker,
  words,
}: Readonly<{ film: Film; speaker: string | undefined; words: string }>) {
  const { t } = useTranslation();
  return (
    <>
      {!speaker && `${t('film.panel.narrator')}: `}
      <span lang={filmLang(film)}>{speaker ? `${speaker}: ${words}` : words}</span>
    </>
  );
}

interface BoardScreenProps {
  readonly film: Film;
  readonly scenes: readonly FilmScene[];
  readonly musicUrl: string | null | undefined;
  readonly onExpired: () => void;
  readonly extra?: ReactNode;
}

/** The storyboard played as pictures, each for its scene's length, with its lines and captions. */
function BoardScreen({ film, scenes, musicUrl, onExpired, extra }: BoardScreenProps) {
  const { t } = useTranslation();
  const timed = scenes.map((scene) => ({ ...scene, ...boardTimes(scene) }));
  const length = timed.reduce((sum, scene) => sum + scene.seconds, 0);
  const [running, setRunning] = useState(false);
  const [muted, setMuted] = useState(false);
  const board = useBoardClock(running, length);
  const { time, cue, playing, seek, voice, voiceFrom, voiceOver } = board;
  const layout = JSON.stringify(timed.map((scene) => [scene.id, scene.seconds, scene.lengths]));
  const [laid, setLaid] = useState({ layout, timed });
  if (laid.layout !== layout) {
    // A line was read again with another length: the board stays at the moment it shows.
    setLaid({ layout, timed });
    seek(samePlace(laid.timed, timed, time));
  }
  const sound = useRef<HTMLDivElement>(null);
  const stop = useCallback(() => setRunning(false), []);
  useBoardStop(sound, playing && !muted, stop);
  useEffect(() => {
    // Else it would go on by itself when a later read makes the board longer.
    if (time >= length) stop();
  }, [time, length, stop]);
  const now = sceneAt(timed, time);
  if (!now) return null;
  const { scene, start, into } = now;
  // The last line that has begun; before the first one begins its words are already shown.
  const begun = lineAt(scene, into);
  const shown = Math.max(0, begun);
  const line = scene.lines[shown];
  const lineFrom = scene.starts[shown] ?? 0;
  const lineLength = scene.lengths[shown] ?? 0;
  const speaker = line && speakerName(film, line.speakerId);
  const offset = Math.max(0, cue.at - start - lineFrom);
  voiceFrom.current = start + lineFrom;
  return (
    <>
      <div
        className="film-screen"
        role="img"
        aria-label={t(scene.cardText ? 'film.player.boardCard' : 'film.player.board', {
          n: scene.position,
          text: scene.cardText,
        })}
      >
        <FilmPicture key={scene.id} item={scene.picture} onExpired={onExpired} />
        {scene.cardText && (
          <p className="film-card-text">
            <span lang={filmLang(film)}>{scene.cardText}</span>
          </p>
        )}
        {line && (
          <p className="film-caption" aria-hidden="true">
            <span>
              <Said
                film={film}
                speaker={speaker}
                words={captionAt(line.words, (into - lineFrom) / lineLength)}
              />
            </span>
          </p>
        )}
      </div>
      {line && (
        <p className="visually-hidden">
          <Said film={film} speaker={speaker} words={line.words} />
        </p>
      )}
      <div ref={sound}>
        {line && begun >= 0 && offset < lineLength && (
          <BoardSound
            key={line.id}
            audio={voice}
            over={voiceOver}
            line={line}
            offset={offset}
            cue={cue}
            playing={playing}
            muted={muted}
            onExpired={onExpired}
          />
        )}
        <FilmBoardMusic
          url={musicUrl}
          playing={playing}
          muted={muted}
          cue={cue}
          time={time}
          length={length}
          onExpired={onExpired}
        />
      </div>
      <FilmControls
        playing={playing}
        muted={muted}
        time={time}
        length={length}
        onToggle={() => {
          if (!playing && time >= length) seek(0);
          setRunning(!playing);
        }}
        onMute={() => setMuted((value) => !value)}
        onSeek={seek}
      >
        {extra}
      </FilmControls>
    </>
  );
}

interface FilmPlayerProps {
  readonly film: Film;
  /** The scene picked in the strip, by index; `null` plays the whole. */
  readonly picked: number | null;
  readonly onWhole: () => void;
  readonly onExpired: () => void;
}

/** The storyboard, then single clips, then the whole film. */
export function FilmPlayer({ film, picked, onWhole, onExpired }: FilmPlayerProps) {
  const { t } = useTranslation();
  const scene = picked === null ? undefined : film.scenes[picked];
  const whole = scene ? undefined : film.film;
  const back = film.film && (
    <button type="button" className="cortex-btn cortex-btn--secondary" onClick={onWhole}>
      {t('film.player.whole')}
    </button>
  );
  let screen: ReactNode;
  if (whole) {
    screen = (
      <VideoScreen
        key="film"
        url={whole.playUrl}
        posterUrl={film.scenes[0]?.picture.url}
        label={t('film.player.film')}
        seconds={(whole.durationMs ?? film.seconds * 1000) / 1000}
        onExpired={onExpired}
      />
    );
  } else if (scene?.clip.url) {
    // The clip in use also plays while another one is made.
    screen = (
      <VideoScreen
        key={`${scene.id}:${takeInUse(film, scene.id)}`}
        url={scene.clip.url}
        posterUrl={scene.picture.url}
        label={t('film.player.clip', { n: scene.position })}
        seconds={scene.seconds}
        onExpired={onExpired}
        extra={back}
      />
    );
  } else {
    screen = (
      <BoardScreen
        key={scene?.id ?? 'board'}
        film={film}
        scenes={scene ? [scene] : film.scenes}
        musicUrl={scene ? undefined : film.musicUrl}
        onExpired={onExpired}
        extra={back}
      />
    );
  }
  return (
    <section className="film-card film-player" aria-label={t('film.player.label')}>
      {screen}
    </section>
  );
}
