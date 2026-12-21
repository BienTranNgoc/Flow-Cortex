import { useSyncExternalStore } from 'react';

const VISIBLE_KEY = 'nodi.support.launcherVisible';
const Y_KEY = 'nodi.support.launcherY';

const listeners = new Set<() => void>();

function notify() {
  for (const listener of listeners) listener();
}

function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

export function getSupportLauncherVisible(): boolean {
  try {
    return window.localStorage.getItem(VISIBLE_KEY) !== 'false';
  } catch {
    return true;
  }
}

export function setSupportLauncherVisible(visible: boolean): void {
  try {
    window.localStorage.setItem(VISIBLE_KEY, visible ? 'true' : 'false');
  } catch {
    // Ignore storage quota/privacy errors.
  }
  notify();
}

export function useSupportLauncherVisible(): [boolean, (visible: boolean) => void] {
  const visible = useSyncExternalStore(
    subscribe,
    getSupportLauncherVisible,
    () => true,
  );
  return [visible, setSupportLauncherVisible];
}

export function getSupportLauncherY(): number | null {
  try {
    const raw = window.localStorage.getItem(Y_KEY);
    if (!raw) return null;
    const parsed = Number(raw);
    return Number.isFinite(parsed) ? parsed : null;
  } catch {
    return null;
  }
}

export function setSupportLauncherY(y: number): void {
  try {
    window.localStorage.setItem(Y_KEY, String(Math.round(y)));
  } catch {
    // Ignore storage errors.
  }
}

export function clampSupportLauncherY(y: number, viewportHeight: number): number {
  const minTop = 72;
  const maxTop = Math.max(minTop, viewportHeight - 72);
  return Math.min(Math.max(y, minTop), maxTop);
}
