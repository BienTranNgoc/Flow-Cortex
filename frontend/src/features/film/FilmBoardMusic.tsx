import { useEffect, useRef, useState } from 'react';
import type { BoardCue } from './useBoardClock';
import { useStableUrl } from './useStableUrl';

/** 16 dB below the lines. */
const LEVEL = 10 ** (-16 / 20);
const FADE_SECONDS = 0.5;
/** A browser that takes back a volume set by the page does so a moment later. */
const VOLUME_CHECK_MS = 100;

interface FilmBoardMusicProps {
  readonly url: string | null | undefined;
  readonly playing: boolean;
  readonly muted: boolean;
  readonly cue: BoardCue;
  /** Where the board is, and how long it lasts, in seconds. */
  readonly time: number;
  readonly length: number;
  readonly onExpired: () => void;
}

/** The film's music under the storyboard. Music that does not load is silent. */
export function FilmBoardMusic(props: FilmBoardMusicProps) {
  const { url, playing, muted, cue, time, length, onExpired } = props;
  const audio = useRef<HTMLAudioElement>(null);
  const { src, renew } = useStableUrl(url, onExpired);
  // On a phone that keeps its own volume the music would cover the lines, so it is left out.
  const [quiet, setQuiet] = useState(false);
  const volume = LEVEL * Math.min(1, Math.max(0, (length - time) / FADE_SECONDS));

  const follow = (at: number) => {
    const element = audio.current;
    if (!element || !(element.duration > 0) || !Number.isFinite(element.duration)) return;
    element.currentTime = at % element.duration;
  };

  useEffect(() => follow(cue.at), [cue]);
  useEffect(() => {
    if (audio.current) audio.current.volume = volume;
  }, [volume, src]);
  useEffect(() => {
    const timer = setTimeout(
      () => setQuiet(audio.current !== null && audio.current.volume <= LEVEL + 0.01),
      VOLUME_CHECK_MS,
    );
    return () => clearTimeout(timer);
  }, [src]);
  useEffect(() => {
    const element = audio.current;
    if (!element) return;
    if (playing && quiet) void element.play()?.catch(() => {});
    else if (!element.paused) element.pause();
  }, [playing, quiet, src]);

  if (!src) return null;
  return (
    <audio
      ref={audio}
      src={src}
      loop
      muted={muted}
      preload="none"
      onLoadedMetadata={() => follow(time)}
      onError={renew}
    />
  );
}
