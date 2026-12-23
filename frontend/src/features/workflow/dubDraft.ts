import { accountIdOf, getToken } from '@flow-cortex/api-client';
import { z } from 'zod';

const PREFIX = 'flow-cortex:dub-draft:';

/** The account is part of the key: a lost session keeps the draft, and only its owner reads it. */
const accountPrefix = (account: string | null) => `${PREFIX}${account ?? ''}:`;
const keyOf = (taskId: string) => accountPrefix(accountIdOf(getToken())) + taskId;

/** The unsent lines the tab kept for this review, only while they still fit its lines. */
export function readDubDraft(taskId: string, count: number): string[] | null {
  try {
    const raw = window.sessionStorage.getItem(keyOf(taskId));
    return raw ? (z.array(z.string()).length(count).safeParse(JSON.parse(raw)).data ?? null) : null;
  } catch {
    return null;
  }
}

/** Keeps the lines for a reload of this tab; `null` forgets them. */
export function keepDubDraft(taskId: string, lines: readonly string[] | null) {
  try {
    if (lines) window.sessionStorage.setItem(keyOf(taskId), JSON.stringify(lines));
    else window.sessionStorage.removeItem(keyOf(taskId));
  } catch {
    // Full or blocked storage: the edits stay on the page and only a reload loses them.
  }
}

/** Forgets the drafts of every account on this tab, or of every account but one. */
export function clearDubDrafts(exceptAccount?: string) {
  try {
    for (const key of Object.keys(window.sessionStorage)) {
      const kept = exceptAccount !== undefined && key.startsWith(accountPrefix(exceptAccount));
      if (key.startsWith(PREFIX) && !kept) window.sessionStorage.removeItem(key);
    }
  } catch {
    // Blocked storage holds no draft.
  }
}
