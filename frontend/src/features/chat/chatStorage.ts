import { getToken } from '@flow-cortex/api-client';
import { z } from 'zod';
import { accountIdOf } from '../../lib/tokenAccount';

const PREFIX = 'chat:';
/** The account signed in now; a view that writes after a request keeps the one it started with. */
export const chatAccount = () => accountIdOf(getToken());
/** Every entry belongs to the account signed in now, so the next one on this tab cannot read it. */
const keyOf = (kind: 'draft' | 'queue', threadId: string) =>
  `${PREFIX}${chatAccount() ?? ''}:${kind}:${threadId}`;
const draftKey = (threadId: string) => keyOf('draft', threadId);
const queueKey = (threadId: string) => keyOf('queue', threadId);

/** The draft slot of the composer that has no conversation yet. */
export const NEW_THREAD = 'new';

/** At most this many messages wait behind a running answer. */
export const MAX_QUEUED = 5;

const queuedMessages = z
  .array(
    z.object({
      /** The idempotency key the message is sent with, so a repeated send starts one turn. */
      key: z.string().min(1),
      text: z.string().min(1),
      attachments: z.array(z.object({ uploadId: z.string(), fileName: z.string() })),
    }),
  )
  .max(MAX_QUEUED);

export type QueuedMessage = z.infer<typeof queuedMessages>[number];

function read(key: string): string | null {
  try {
    return window.sessionStorage.getItem(key);
  } catch {
    return null;
  }
}

function write(key: string, value: string | null) {
  try {
    if (value === null) window.sessionStorage.removeItem(key);
    else window.sessionStorage.setItem(key, value);
  } catch {
    // shortcut: a full or blocked storage keeps the text in memory only, so leaving the thread loses it.
  }
}

export const readDraft = (threadId: string) => read(draftKey(threadId)) ?? '';

/** Keeps the draft; does nothing once `account`, whose text it is, is no longer the one signed in. */
export function writeDraft(threadId: string, text: string, account = chatAccount()) {
  if (account === chatAccount()) write(draftKey(threadId), text === '' ? null : text);
}

export function readQueue(threadId: string): QueuedMessage[] {
  try {
    return queuedMessages.parse(JSON.parse(read(queueKey(threadId)) ?? '[]'));
  } catch {
    return [];
  }
}

/** Keeps the queue; does nothing once `account`, whose messages they are, is no longer the one signed in. */
export function writeQueue(
  threadId: string,
  queue: readonly QueuedMessage[],
  account = chatAccount(),
) {
  if (account !== chatAccount()) return;
  write(queueKey(threadId), queue.length === 0 ? null : JSON.stringify(queue));
}

/** Drops what the tab kept for a deleted conversation. */
export function forgetThread(threadId: string) {
  writeDraft(threadId, '');
  writeQueue(threadId, []);
}

/** Drops every kept draft and queue, so the next account on this tab never sees them. */
export function clearChatStorage() {
  try {
    const keys = Object.keys(window.sessionStorage).filter((key) => key.startsWith(PREFIX));
    for (const key of keys) window.sessionStorage.removeItem(key);
  } catch {
    // Storage is blocked, so nothing was kept.
  }
}
