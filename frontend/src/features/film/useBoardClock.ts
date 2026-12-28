import { useEffect, useRef, useState } from 'react';

const TICK_MS = 100;
/** How long the board waits for a sound that does not move on. */
const PATIENCE_SECONDS = 3;

/** Where the board was last moved to by hand; a new object each time. */
export interface BoardCue {
  readonly at: number;
}

/**
 * The time of a storyboard of `length` seconds. While a line is heard its sound leads, so that the
 * picture and the caption wait for one that loads slowly; else the time that really passed counts.
 */
export function useBoardClock(running: boolean, length: number) {
  /** The sound of the line shown, and when on the board it begins. */
  const voice = useRef<HTMLAudioElement>(null);
  const voiceFrom = useRef(0);
  /** Whether that sound ended or was given up: it is not played again until the board is moved. */
  const voiceOver = useRef(false);
  const [time, setTime] = useState(0);
  const [cue, setCue] = useState<BoardCue>({ at: 0 });
  const playing = running && time < length;

  useEffect(() => {
    if (!playing) return undefined;
    let last = performance.now();
    let heard = -1;
    let waited = 0;
    const timer = setInterval(() => {
      const now = performance.now();
      const passed = (now - last) / 1000;
      last = now;
      const sound = voice.current;
      if (sound && !voiceOver.current) {
        if (!sound.paused && !sound.ended && !sound.error) {
          waited = sound.currentTime === heard ? waited + passed : 0;
          heard = sound.currentTime;
          if (waited < PATIENCE_SECONDS) {
            setTime(Math.min(length, Math.max(cue.at, voiceFrom.current + heard)));
            return;
          }
        }
        // Later it would start where it stopped and take the board back with it.
        voiceOver.current = true;
        sound.pause();
      }
      waited = 0;
      setTime((value) => Math.min(length, value + passed));
    }, TICK_MS);
    return () => clearInterval(timer);
  }, [playing, length, cue]);

  const seek = (to: number) => {
    setTime(to);
    setCue({ at: to });
  };
  return { time, cue, playing, seek, voice, voiceFrom, voiceOver };
}
