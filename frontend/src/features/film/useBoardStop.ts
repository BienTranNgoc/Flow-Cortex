import { useEffect, type RefObject } from 'react';

/** Pauses every video and sound in `root` that can be heard, except those within `own`. */
export function stopOthers(root: ParentNode, own: Node | null): void {
  root.querySelectorAll<HTMLMediaElement>('audio, video').forEach((media) => {
    if (!media.muted && !media.paused && !own?.contains(media)) media.pause();
  });
}

/**
 * Stops the other sounds when the storyboard starts or gets its sound back, and the storyboard when
 * a sound or video outside `own` starts: its clock runs without the element that was paused. A page
 * out of sight stops it too: browsers slow its clock there, but not its sounds. A muted player
 * neither stops nor is stopped.
 */
export function useBoardStop(
  own: RefObject<HTMLElement>,
  listening: boolean,
  stop: () => void,
): void {
  useEffect(() => {
    if (!listening) return undefined;
    stopOthers(document, own.current);
    const onPlay = (event: Event) => {
      const started = event.target as HTMLMediaElement;
      if (!started.muted && !own.current?.contains(started)) stop();
    };
    const onHidden = () => {
      if (document.hidden) stop();
    };
    document.addEventListener('play', onPlay, true);
    document.addEventListener('visibilitychange', onHidden);
    return () => {
      document.removeEventListener('play', onPlay, true);
      document.removeEventListener('visibilitychange', onHidden);
    };
  }, [own, listening, stop]);
}
