import { useEffect } from 'react';

/** Asks the browser to confirm leaving the page while `active` (a field holds text no write has carried). */
export function useBeforeUnloadGuard(active: boolean) {
  useEffect(() => {
    if (!active) return;
    const guard = (event: BeforeUnloadEvent) => {
      event.preventDefault();
      // Deprecated, but older Safari shows the leave prompt only when it is set.
      event.returnValue = '';
    };
    window.addEventListener('beforeunload', guard);
    return () => window.removeEventListener('beforeunload', guard);
  }, [active]);
}
