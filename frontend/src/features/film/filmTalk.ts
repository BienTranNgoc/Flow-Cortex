import { FilmProposalKind } from '@flow-cortex/api-client';
import { z } from 'zod';

const PREFIX = 'flow-cortex:film-talk:';
const MAX_ENTRIES = 60;

/** The account is part of the key: a lost session keeps the talk, and only its owner reads it. */
const accountPrefix = (account: string | null) => `${PREFIX}${account ?? ''}:`;

/** Grows through the talk, so that an entry stays itself when the oldest ones go. */
const id = z.number();

const entrySchema = z.discriminatedUnion('mine', [
  /** A question, about the scene picked when it was asked. */
  z.object({ id, mine: z.literal(true), text: z.string(), sceneId: z.string().optional() }),
  z.object({
    id,
    mine: z.literal(false),
    text: z.string(),
    proposals: z.array(
      z.object({
        kind: z.nativeEnum(FilmProposalKind),
        // The server sends `null` for a missing one.
        id: z.string().nullish(),
        words: z.string().nullish(),
        after: z.number().nullish(),
        // What the page showed when the answer came.
        kept: z.boolean().optional(),
        finished: z.boolean().optional(),
      }),
    ),
    dropped: z.boolean(),
  }),
]);

export type TalkEntry = z.infer<typeof entrySchema>;
export type Asked = Extract<TalkEntry, { mine: true }>;

/** What the tab kept of the talk about this film; damaged entries are left out. */
export function readFilmTalk(account: string | null, filmId: string): readonly TalkEntry[] {
  try {
    const raw = window.sessionStorage.getItem(accountPrefix(account) + filmId);
    const entries: unknown = raw ? JSON.parse(raw) : [];
    if (!Array.isArray(entries)) return [];
    return entries.flatMap((entry) => entrySchema.safeParse(entry).data ?? []);
  } catch {
    return [];
  }
}

/** Keeps the last entries for a reload of this tab, and gives them back. */
export function keepFilmTalk(
  account: string | null,
  filmId: string,
  entries: readonly TalkEntry[],
): readonly TalkEntry[] {
  const last = entries.slice(-MAX_ENTRIES);
  try {
    window.sessionStorage.setItem(accountPrefix(account) + filmId, JSON.stringify(last));
  } catch {
    // Full or blocked storage: the talk stays on the page and only a reload loses it.
  }
  return last;
}

/** Forgets the talks of every account on this tab, or of every account but one. */
export function clearFilmTalks(exceptAccount?: string) {
  try {
    for (const key of Object.keys(window.sessionStorage)) {
      const kept = exceptAccount !== undefined && key.startsWith(accountPrefix(exceptAccount));
      if (key.startsWith(PREFIX) && !kept) window.sessionStorage.removeItem(key);
    }
  } catch {
    // Blocked storage holds no talk.
  }
}
