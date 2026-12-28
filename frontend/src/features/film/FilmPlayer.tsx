import type { Film, FilmLine, FilmScene } from '@flow-cortex/api-client';
import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { FilmControls } from './FilmControls';
import { boardTimes, filmLang, sceneAt, speakerName, takeInUse } from './filmModel';
import { FilmPicture } from './FilmPicture';
import { useBoardStop } from './useBoardStop';
import { useStableUrl } from './useStableUrl';

const TICK_SECONDS = 0.1;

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

/** The sound of the line shown, played while the board plays. */
function BoardSound({
  line,
  playing,
  muted,
  onExpired,
}: Readonly<{ line: FilmLine; playing: boolean; muted: boolean; onExpired: () => void }>) {
  const audio = useRef<HTMLAudioElement>(null);
  const { src, renew } = useStableUrl(line.sound.url, onExpired);
  useEffect(() => {
    const element = audio.current;
    if (!element) return;
    if (playing) void element.play()?.catch(() => {});
    else if (!element.paused) element.pause();
  }, [playing, src]);
  return src ? <audio ref={audio} src={src} muted={muted} onError={renew} /> : null;
}

interface BoardScreenProps {
  readonly film: Film;
  readonly scenes: readonly FilmScene[];
  readonly onExpired: () => void;
  readonly extra?: ReactNode;
}

/** The storyboard played as pictures, each for its scene's length, with its lines and captions. */
function BoardScreen({ film, scenes, onExpired, extra }: BoardScreenProps) {
  const { t } = useTranslation();
  const timed = scenes.map((scene) => ({ ...scene, ...boardTimes(scene) }));
  const length = timed.reduce((sum, scene) => sum + scene.seconds, 0);
  const [time, setTime] = useState(0);
  const [running, setRunning] = useState(false);
  const [muted, setMuted] = useState(false);
  const playing = running && time < length;
  const sound = useRef<HTMLDivElement>(null);
  const stop = useCallback(() => setRunning(false), []);
  useBoardStop(sound, playing && !muted, stop);
  useEffect(() => {
    if (!playing) return undefined;
    const timer = setInterval(
      () => setTime((value) => Math.min(length, value + TICK_SECONDS)),
      TICK_SECONDS * 1000,
    );
    return () => clearInterval(timer);
  }, [playing, length]);
  const now = sceneAt(timed, time);
  if (!now) return null;
  const { scene, into } = now;
  // The last line that has begun; before the first one begins its words are already shown.
  const begun = scene.starts.filter((start) => into >= start).length - 1;
  const line = scene.lines[Math.max(0, begun)];
  const who = line && (speakerName(film, line.speakerId) ?? t('film.panel.narrator'));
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
          <p className="film-caption">
            <span lang={filmLang(film)}>{`${who}: ${line.words}`}</span>
          </p>
        )}
      </div>
      <div ref={sound}>
        {line && begun >= 0 && (
          <BoardSound
            key={line.id}
            line={line}
            playing={playing}
            muted={muted}
            onExpired={onExpired}
          />
        )}
      </div>
      <FilmControls
        playing={playing}
        muted={muted}
        time={time}
        length={length}
        onToggle={() => {
          if (!playing && time >= length) setTime(0);
          setRunning(!playing);
        }}
        onMute={() => setMuted((value) => !value)}
        onSeek={setTime}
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
