import { z } from 'zod';

const PREFIX = 'flow-cortex:dub-draft:';

/** The unsent lines the tab kept for this review, only while they still fit its lines. */
export function readDubDraft(taskId: string, count: number): string[] | null {
  try {
    const raw = window.sessionStorage.getItem(PREFIX + taskId);
    return raw ? (z.array(z.string()).length(count).safeParse(JSON.parse(raw)).data ?? null) : null;
  } catch {
    return null;
  }
}

/** Keeps the lines for a reload of this tab; `null` forgets them. */
export function keepDubDraft(taskId: string, lines: readonly string[] | null) {
  try {
    if (lines) window.sessionStorage.setItem(PREFIX + taskId, JSON.stringify(lines));
    else window.sessionStorage.removeItem(PREFIX + taskId);
  } catch {
    // Full or blocked storage: the edits stay on the page and only a reload loses them.
  }
}

/** Forgets every draft, so the next person who signs in on this tab finds none. */
export function clearDubDrafts() {
  try {
    for (const key of Object.keys(window.sessionStorage)) {
      if (key.startsWith(PREFIX)) window.sessionStorage.removeItem(key);
    }
  } catch {
    // Blocked storage holds no draft.
  }
}
