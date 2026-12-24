import { useEffect, type RefObject } from 'react';

/**
 * Stops the storyboard when a sound or video outside `own` starts: its clock runs without the
 * element that was paused. A muted player neither stops nor is stopped.
 */
export function useBoardStop(
  own: RefObject<HTMLElement>,
  listening: boolean,
  stop: () => void,
): void {
  useEffect(() => {
    if (!listening) return undefined;
    const onPlay = (event: Event) => {
      const started = event.target as HTMLMediaElement;
      if (!started.muted && !own.current?.contains(started)) stop();
    };
    document.addEventListener('play', onPlay, true);
    return () => document.removeEventListener('play', onPlay, true);
  }, [own, listening, stop]);
}
