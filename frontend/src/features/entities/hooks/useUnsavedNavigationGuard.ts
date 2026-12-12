import { useCallback, useEffect, useRef, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';

export function useUnsavedNavigationGuard(dirty: boolean) {
  const navigate = useNavigate();
  const location = useLocation();
  const [pending, setPending] = useState(false);
  const pendingActionRef = useRef<(() => void) | null>(null);
  const dirtyRef = useRef(dirty);
  const currentUrlRef = useRef(`${location.pathname}${location.search}${location.hash}`);

  dirtyRef.current = dirty;
  currentUrlRef.current = `${location.pathname}${location.search}${location.hash}`;

  useEffect(() => {
    if (!dirty) {
      pendingActionRef.current = null;
      setPending(false);
      return;
    }

    const onBeforeUnload = (event: BeforeUnloadEvent) => {
      event.preventDefault();
    };

    const onDocumentClick = (event: MouseEvent) => {
      if (
        event.defaultPrevented ||
        event.button !== 0 ||
        event.metaKey ||
        event.ctrlKey ||
        event.shiftKey ||
        event.altKey ||
        !(event.target instanceof Element)
      ) {
        return;
      }
      const anchor = event.target.closest<HTMLAnchorElement>('a[href]');
      if (!anchor || anchor.target === '_blank' || anchor.hasAttribute('download')) {
        return;
      }
      let destination: URL;
      try {
        destination = new URL(anchor.href, window.location.href);
      } catch {
        return;
      }
      if (destination.origin !== window.location.origin) {
        return;
      }
      const nextUrl = `${destination.pathname}${destination.search}${destination.hash}`;
      if (nextUrl === currentUrlRef.current) {
        return;
      }
      event.preventDefault();
      event.stopPropagation();
      pendingActionRef.current = () => navigate(nextUrl);
      setPending(true);
    };

    window.addEventListener('beforeunload', onBeforeUnload);
    document.addEventListener('click', onDocumentClick, true);
    return () => {
      window.removeEventListener('beforeunload', onBeforeUnload);
      document.removeEventListener('click', onDocumentClick, true);
    };
  }, [dirty, navigate]);

  const guardAction = useCallback((fn: () => void) => {
    if (!dirtyRef.current) {
      fn();
      return;
    }
    pendingActionRef.current = fn;
    setPending(true);
  }, []);

  const confirmLeave = useCallback(() => {
    const action = pendingActionRef.current;
    pendingActionRef.current = null;
    setPending(false);
    action?.();
  }, []);

  const cancelLeave = useCallback(() => {
    pendingActionRef.current = null;
    setPending(false);
  }, []);

  return {
    pending,
    guardAction,
    confirmLeave,
    cancelLeave,
  };
}
