import type { UseQueryResult } from '@tanstack/react-query';
import { useEffect, useRef, type RefObject } from 'react';

/**
 * Reads the query again for a "try again" button. The button leaves while the query loads, so
 * focus moves to the heading once there is an answer, good or bad.
 */
export function useRetry(
  query: Pick<UseQueryResult<unknown>, 'data' | 'error' | 'isFetching' | 'refetch'>,
  headingRef: RefObject<HTMLElement>,
) {
  const { data, error, isFetching, refetch } = query;
  const pressed = useRef(false);
  // `data` and `error` too: a quick answer can arrive before a render ever saw `isFetching`.
  useEffect(() => {
    if (!pressed.current || isFetching) return;
    pressed.current = false;
    headingRef.current?.focus();
  }, [data, error, isFetching, headingRef]);
  return () => {
    pressed.current = true;
    void refetch();
  };
}
