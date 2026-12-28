import { useCallback, useEffect, useState } from 'react';

export type SidebarMode = 'pinned' | 'rail';

export const SIDEBAR_MODE_KEY = 'flow-cortex:sidebar-mode';
const DESKTOP_QUERY = '(min-width: 1024px)';

/** Labels are the safe default: only the exact stored `rail` collapses the sidebar. */
export function parseSidebarMode(raw: string | null): SidebarMode {
  return raw === 'rail' ? 'rail' : 'pinned';
}

function readStoredMode(): SidebarMode {
  try {
    return parseSidebarMode(localStorage.getItem(SIDEBAR_MODE_KEY));
  } catch {
    // Storage can be blocked; the sidebar then lives in memory for the session.
    return 'pinned';
  }
}

export function useSidebarMode() {
  const [mode, setMode] = useState<SidebarMode>(readStoredMode);
  const updateMode = useCallback((next: SidebarMode) => {
    try {
      localStorage.setItem(SIDEBAR_MODE_KEY, next);
    } catch {
      // Not persisted; the choice still applies until reload.
    }
    setMode(next);
  }, []);
  const toggle = useCallback(
    () => updateMode(mode === 'pinned' ? 'rail' : 'pinned'),
    [mode, updateMode],
  );
  return { mode, setMode: updateMode, toggle };
}

/**
 * The mode the shell shows. Chat has a list of its own and a film page needs the width, so there the
 * sidebar starts as the rail; a toggle there holds until the app reloads and leaves the stored
 * choice alone. `inChat` is true on both.
 */
export function useShownSidebarMode(stored: SidebarMode, pathname: string) {
  const inChat =
    pathname === '/chat' || pathname.startsWith('/chat/') || /^\/films\/./.test(pathname);
  const [chatMode, setChatMode] = useState<SidebarMode>('rail');
  const toggleInChat = useCallback(
    () => setChatMode((mode) => (mode === 'pinned' ? 'rail' : 'pinned')),
    [],
  );
  return { shown: inChat ? chatMode : stored, inChat, toggleInChat };
}

function canMatchMedia(): boolean {
  return typeof window.matchMedia === 'function';
}

/** True at 1024px and wider; a browser without `matchMedia` counts as desktop. */
export function useIsDesktop(): boolean {
  const [desktop, setDesktop] = useState(() =>
    canMatchMedia() ? window.matchMedia(DESKTOP_QUERY).matches : true,
  );
  useEffect(() => {
    if (!canMatchMedia()) return;
    const query = window.matchMedia(DESKTOP_QUERY);
    const onChange = (event: MediaQueryListEvent) => setDesktop(event.matches);
    setDesktop(query.matches);
    query.addEventListener('change', onChange);
    return () => query.removeEventListener('change', onChange);
  }, []);
  return desktop;
}
