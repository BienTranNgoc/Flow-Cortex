import { ApiError, authHeaders, unwrap, type ProblemDetail } from '@flow-cortex/api-client';
import { z } from 'zod';

const ownerPassportSchema = z.object({
  code: z.string(),
  url: z.string().nullish(),
  qr: z.string().startsWith('data:image/svg+xml;base64,').nullish(),
  enabled: z.boolean(),
  showLines: z.boolean(),
});

export type OwnerPassport = z.infer<typeof ownerPassportSchema>;

export interface PassportSettings {
  showLines?: boolean;
  enabled?: boolean;
}

const lineSchema = z.object({
  index: z.number().int(),
  startMs: z.number(),
  endMs: z.number(),
  zh: z.string(),
  draft: z.string(),
  approved: z.string(),
  voiced: z.string().nullish(),
  class: z.enum(['kept', 'edited', 'shortened']),
});

const publicPassportSchema = z.object({
  total: z.number().int(),
  kept: z.number().int(),
  edited: z.number().int(),
  /** Null when the run did not record whether the AI shortened lines after approval. */
  shortened: z
    .number()
    .int()
    .nullish()
    .transform((count) => count ?? null),
  voice: z.enum(['female', 'male']),
  durationMs: z.number(),
  exportedAt: z.string().datetime({ offset: true }),
  file: z.object({ sha256: z.string().regex(/^[0-9a-f]{64}$/), bytes: z.number().int() }),
  linesPublic: z.boolean(),
  lines: z.array(lineSchema).optional(),
});

export type PassportLine = z.infer<typeof lineSchema>;
export type PublicPassport = z.infer<typeof publicPassportSchema>;

async function send(url: string, init: RequestInit): Promise<{ status: number; data: unknown }> {
  const response = await fetch(url, init);
  const body = await response.text();
  let data: unknown;
  try {
    data = body ? JSON.parse(body) : undefined;
  } catch {
    // A proxy's own error page is not JSON; the status still says what happened.
    if (response.ok) throw new Error('The answer is not JSON');
  }
  return { status: response.status, data };
}

// shortcut: a 401 here signs out instead of refreshing the session first; replace this and `send`
// with the generated client's passport calls once it has them.
function sendOwner(runId: string, method: string, body?: PassportSettings) {
  const headers = new Headers(authHeaders().headers);
  if (body) headers.set('Content-Type', 'application/json');
  return unwrap(
    send(`/api/v1/runs/${runId}/passport`, {
      method,
      headers,
      ...(body ? { body: JSON.stringify(body) } : {}),
    }),
  );
}

/** The run's passport, or `null` when none was created yet. */
export async function readOwnerPassport(runId: string): Promise<OwnerPassport | null> {
  try {
    return ownerPassportSchema.parse(await sendOwner(runId, 'GET'));
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) return null;
    throw error;
  }
}

export async function createPassport(runId: string, showLines: boolean): Promise<OwnerPassport> {
  return ownerPassportSchema.parse(await sendOwner(runId, 'POST', { showLines }));
}

export async function changePassport(
  runId: string,
  settings: PassportSettings,
): Promise<OwnerPassport> {
  return ownerPassportSchema.parse(await sendOwner(runId, 'PATCH', settings));
}

/** Read as a stranger would: no token and no cookie, so a sign-in never changes what is shown. */
export async function readPublicPassport(code: string): Promise<PublicPassport> {
  const { status, data } = await send(`/api/v1/passports/${encodeURIComponent(code)}`, {
    method: 'GET',
    credentials: 'omit',
  });
  if (status >= 400) throw new ApiError(status, data as ProblemDetail | undefined);
  return publicPassportSchema.parse(data);
}
