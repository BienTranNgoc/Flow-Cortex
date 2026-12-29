import { useEffect, useRef, useState } from 'react';

const COLUMN_QUERY = '(min-width: 1180px)';

function columnQuery(): MediaQueryList | undefined {
  return typeof window.matchMedia === 'function' ? window.matchMedia(COLUMN_QUERY) : undefined;
}

/** Whether the assistant has a column of its own; below that, and without `matchMedia`, a tab. */
export function useAssistantColumn(): boolean {
  const [wide, setWide] = useState(() => columnQuery()?.matches ?? false);
  useEffect(() => {
    const query = columnQuery();
    if (!query) return;
    const update = () => setWide(query.matches);
    update();
    query.addEventListener('change', update);
    return () => query.removeEventListener('change', update);
  }, []);
  return wide;
}

/**
 * Tells the style sheet how far down the page the column starts, below the film's header and its
 * notes, so that all of it is in sight before the page is scrolled. `shown` is whether it is there.
 */
export function useColumnTop(shown: boolean) {
  const work = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const element = work.current;
    if (!shown || !element) return;
    const measure = () => {
      const top = element.getBoundingClientRect().top + window.scrollY;
      element.style.setProperty('--film-column-top', `${Math.ceil(top)}px`);
    };
    measure();
    window.addEventListener('resize', measure);
    // A note that comes or goes above the column changes the height of the page.
    const page = element.parentElement;
    const observer = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(measure);
    if (page) observer?.observe(page);
    return () => {
      window.removeEventListener('resize', measure);
      observer?.disconnect();
    };
  }, [shown]);
  return work;
}
