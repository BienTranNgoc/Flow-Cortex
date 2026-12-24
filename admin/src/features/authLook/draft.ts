import { z } from 'zod';

const KEY = 'flow-cortex-admin:auth-look-draft';

const draftSchema = z.discriminatedUnion('mode', [
  z.object({
    mode: z.enum(['now', 'plan', 'end']),
    look: z.enum(['christmas', 'tet']),
    start: z.string(),
    end: z.string(),
    /** The period being changed, with the version the admin was looking at. */
    period: z.object({ id: z.string(), version: z.number(), startsAt: z.string() }).optional(),
  }),
  z.object({ mode: z.literal('confirm') }),
]);

export type Draft = z.infer<typeof draftSchema>;
export type FormDraft = Exclude<Draft, { mode: 'confirm' }>;

export function saveDraft(draft: Draft): void {
  try {
    window.sessionStorage.setItem(KEY, JSON.stringify(draft));
  } catch {
    // Without storage the entered times are lost with the session; nothing else depends on it.
  }
}

export function readDraft(): Draft | null {
  try {
    const stored = window.sessionStorage.getItem(KEY);
    return stored ? (draftSchema.safeParse(JSON.parse(stored)).data ?? null) : null;
  } catch {
    return null;
  }
}

export function clearDraft(): void {
  try {
    window.sessionStorage.removeItem(KEY);
  } catch {
    // Nothing was stored.
  }
}
