import {
  ApiError,
  authHeaders,
  createRunPassport,
  getRunPassport,
  unwrap,
  updateRunPassport,
  type ProblemDetail,
} from '@flow-cortex/api-client';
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

/** The run's passport, or `null` when none was created yet. */
export async function readOwnerPassport(runId: string): Promise<OwnerPassport | null> {
  try {
    return ownerPassportSchema.parse(await unwrap(getRunPassport(runId, authHeaders())));
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) return null;
    throw error;
  }
}

export async function createPassport(runId: string, showLines: boolean): Promise<OwnerPassport> {
  return ownerPassportSchema.parse(
    await unwrap(createRunPassport(runId, { showLines }, authHeaders())),
  );
}

export async function changePassport(
  runId: string,
  settings: PassportSettings,
): Promise<OwnerPassport> {
  return ownerPassportSchema.parse(await unwrap(updateRunPassport(runId, settings, authHeaders())));
}

/**
 * Read as a stranger would: no token and no cookie, so a sign-in never changes what is shown. The
 * shared client would attach the member's token.
 */
export async function readPublicPassport(code: string): Promise<PublicPassport> {
  const response = await fetch(`/api/v1/passports/${encodeURIComponent(code)}`, {
    credentials: 'omit',
  });
  if (!response.ok) {
    // A proxy's own error page is not JSON; the status still says what happened.
    const problem = (await response.json().catch(() => undefined)) as ProblemDetail | undefined;
    throw new ApiError(response.status, problem);
  }
  return publicPassportSchema.parse(await response.json());
}
