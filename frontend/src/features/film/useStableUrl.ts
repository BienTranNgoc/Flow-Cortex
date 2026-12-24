import { useReducer, useRef } from 'react';

const fileOf = (url: string | null | undefined) => url?.split('?')[0];

/**
 * The address a picture, video or sound plays from. A later read signs the same file again; the
 * first address is kept so that nothing restarts, until it fails to load and `renew` drops it.
 */
export function useStableUrl(url: string | null | undefined, onExpired?: () => void) {
  const kept = useRef(url);
  const failed = useRef<string>();
  const [, redraw] = useReducer((count: number) => count + 1, 0);
  if (fileOf(url) !== fileOf(kept.current) || kept.current === failed.current) kept.current = url;
  const renew = () => {
    if (!kept.current || failed.current === kept.current) return;
    failed.current = kept.current;
    redraw();
    onExpired?.();
  };
  return { src: kept.current ?? undefined, renew };
}
