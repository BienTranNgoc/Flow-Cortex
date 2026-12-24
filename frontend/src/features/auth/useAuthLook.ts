import { getAuthLook } from '@flow-cortex/api-client';
import { useState, useSyncExternalStore } from 'react';
import { z } from 'zod';
import { seasonLoaders, type Season, type SeasonLook } from './looks/season';

export const AUTH_LOOK_KEY = 'flow-cortex:auth-look';
/** An answer or an art chunk that takes longer than this is ignored. */
export const AUTH_LOOK_TIMEOUT_MS = 3000;

const answerSchema = z.object({
  look: z.enum(['default', 'christmas', 'tet']),
  endsAt: z.string().nullable(),
});

let current: Season | null = null;
/** Set once per page load; calling it drops whatever is still pending. */
let cancel: (() => void) | null = null;
const listeners = new Set<() => void>();

function publish(season: Season | null) {
  current = season;
  listeners.forEach((listener) => listener());
}

function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

/** The last answer on this device, while its end is still ahead. Storage may be unavailable. */
function remembered(): SeasonLook | null {
  try {
    const stored = answerSchema.parse(JSON.parse(localStorage.getItem(AUTH_LOOK_KEY) ?? 'null'));
    const ahead = Date.parse(stored.endsAt ?? '') > Date.now();
    return stored.look !== 'default' && ahead ? stored.look : null;
  } catch {
    return null;
  }
}

function remember(answer: z.infer<typeof answerSchema>) {
  try {
    if (answer.look === 'default') localStorage.removeItem(AUTH_LOOK_KEY);
    else localStorage.setItem(AUTH_LOOK_KEY, JSON.stringify(answer));
  } catch {
    // without storage the next visit starts from the default look
  }
}

/** A look counts only once its art is here; art that fails to load means the default look. */
function load(look: SeasonLook): Promise<Season | null> {
  return seasonLoaders[look]().then(
    (art) => ({ look, art }),
    () => null,
  );
}

async function read(signal: AbortSignal) {
  const response = await getAuthLook({ signal });
  if (response.status !== 200) throw new Error('auth look unavailable');
  return answerSchema.parse(response.data);
}

/** Starts from the remembered look, then lets one read of the live look settle it for good. */
function begin() {
  if (cancel) return;
  const abort = new AbortController();
  const start = remembered();
  const fallback = start ? load(start) : Promise.resolve(null);
  let settled = false;
  let overruled = false;
  const stop = () => {
    settled = true;
    clearTimeout(timer);
  };
  const settle = (season: Season | null) => {
    if (settled) return;
    stop();
    publish(season);
  };
  const timer = setTimeout(() => {
    abort.abort();
    settle(!overruled && current?.art ? current : null);
  }, AUTH_LOOK_TIMEOUT_MS);
  cancel = () => {
    stop();
    abort.abort();
  };

  if (start) {
    current = { look: start, art: null };
    void fallback.then((season) => {
      if (!settled && !overruled) publish(season);
    });
  }

  void read(abort.signal).then(
    (answer) => {
      if (abort.signal.aborted) return;
      remember(answer);
      overruled = answer.look !== start;
      if (answer.look === 'default') settle(null);
      else void load(answer.look).then(settle);
    },
    () => {
      if (!abort.signal.aborted) void fallback.then(settle);
    },
  );
}

/** The seasonal look of the auth screens, read once per page load; null is the default look. */
export function useAuthLook(): Season | null {
  // Before the store is read, so the first paint already has the remembered look.
  useState(begin);
  return useSyncExternalStore(subscribe, () => current);
}

/** For tests: the next mount behaves like a new page load. */
export function forgetAuthLook() {
  cancel?.();
  cancel = null;
  current = null;
}
