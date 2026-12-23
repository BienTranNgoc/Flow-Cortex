import { z } from 'zod';

/**
 * Mirrors `WorkflowsController.StartRunRequest` for a workflow whose first step runs inline —
 * `input` is optional: the seeded `echo` demo just returns whatever is given, including nothing.
 */
export const startRunSchema = z.object({
  input: z.string().optional(),
});

export type StartRunFormValues = z.infer<typeof startRunSchema>;

/** The voices a dub run accepts (`options.voice`); the server refuses any other value. */
export const voiceSchema = z.enum(['female', 'male']);

export type Voice = z.infer<typeof voiceSchema>;

export type SalesField = 'product' | 'price' | 'offer';

/** The longest product name or offer the server takes (`options.sales`). */
export const SALES_TEXT_MAX = 80;

/** A typed price as whole VND: `199000`, `199.000` or `199,000`, within the server's bounds. */
export const priceSchema = z
  .string()
  .trim()
  .regex(/^(?:\d+|\d{1,3}(?:\.\d{3})+|\d{1,3}(?:,\d{3})+)$/)
  .transform((text) => Number(text.replace(/[.,]/g, '')))
  .pipe(z.number().min(1_000).max(1_000_000_000));

const MEGABYTE = 1024 * 1024;

/**
 * The server's default formats and caps per kind (`flowcortex.media.upload`), extensions in the
 * order the server lists them. Checked on pick only so a member hears about a wrong file before
 * uploading it; `/uploads` and the run start decide when an operator changed a cap.
 */
export interface UploadKind {
  extensions: readonly string[];
  maxBytes: number;
}

export const VIDEO: UploadKind = { extensions: ['mp4', 'mov', 'webm', 'mkv'], maxBytes: 500 * MEGABYTE };
export const AUDIO: UploadKind = { extensions: ['mp3', 'wav', 'm4a'], maxBytes: 100 * MEGABYTE };
export const IMAGE: UploadKind = {
  extensions: ['jpg', 'jpeg', 'png', 'webp'],
  maxBytes: 10 * MEGABYTE,
};
export const DOCUMENT: UploadKind = {
  extensions: ['pdf', 'docx', 'xlsx'],
  maxBytes: 20 * MEGABYTE,
};
const MEDIA_KINDS: readonly UploadKind[] = [VIDEO, AUDIO];

/** A translation key with its values, so a problem already on screen follows a language switch. */
export interface FileProblem {
  messageKey: string;
  values?: Record<string, string | number>;
}

/** Lower-case extension of `fileName` without the dot, or `''` when it has none. */
export function extensionOf(fileName: string): string {
  const dot = fileName.lastIndexOf('.');
  return dot < 0 ? '' : fileName.slice(dot + 1).toLowerCase();
}

/**
 * The server's `errors.size` sentence for `kind` (word for word in English) when `file` is empty
 * or over the kind's cap; exactly the cap is accepted.
 */
export function sizeProblem(file: File, kind: UploadKind): FileProblem | null {
  if (file.size >= 1 && file.size <= kind.maxBytes) {
    return null;
  }
  const formats = kind.extensions.map((extension) => `.${extension}`).join(', ');
  return {
    messageKey: 'workflow.validation.kindSize',
    values: { max: kind.maxBytes / MEGABYTE, formats },
  };
}

const MAX_LINK_LENGTH = 2048;
const LINK = /^https?:\/\/([^/?#]*)/i;

function hasSpaceOrControl(text: string): boolean {
  return Array.from(text).some((char) => {
    const code = char.codePointAt(0) ?? 0;
    return code <= 0x20 || (code >= 0x7f && code <= 0x9f) || /\s/.test(char);
  });
}

/**
 * Why `text` cannot start a link workflow, or `null`: after trimming, an `http` or `https` link
 * with a host, no user info, no space or control character, and at most 2048 characters, the
 * server's own rule so the refusal needs no request.
 */
export function linkProblem(text: string): FileProblem | null {
  const link = text.trim();
  const authority = LINK.exec(link)?.[1];
  const host = authority?.replace(/:\d*$/, '');
  const valid =
    link.length <= MAX_LINK_LENGTH &&
    !hasSpaceOrControl(link) &&
    authority !== undefined &&
    !authority.includes('@') &&
    !!host;
  return valid ? null : { messageKey: 'workflow.validation.linkRequired' };
}

export const NO_FILE: FileProblem = { messageKey: 'workflow.validation.noFile' };

export const PRICE_PROBLEM: FileProblem = { messageKey: 'dub.start.priceProblem' };

export const NO_DOCUMENT: FileProblem = { messageKey: 'workflow.validation.noDocument' };

/** Why a picked file cannot be read as a document, or `null` when it may be uploaded. */
export function documentFileProblem(file: File): FileProblem | null {
  return DOCUMENT.extensions.includes(extensionOf(file.name))
    ? sizeProblem(file, DOCUMENT)
    : { messageKey: 'workflow.validation.documentType' };
}

/** Why a picked file cannot be checked, or `null` when it may be uploaded. */
export function mediaFileProblem(file: File): FileProblem | null {
  const extension = extensionOf(file.name);
  const kind = MEDIA_KINDS.find((candidate) => candidate.extensions.includes(extension));
  if (!kind) {
    return { messageKey: 'workflow.validation.fileType' };
  }
  return sizeProblem(file, kind);
}
