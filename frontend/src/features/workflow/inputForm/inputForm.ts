import { ApiError, type WorkflowInputField } from '@flow-cortex/api-client';
import { imageFileProblem } from '../ad-video/adVideoUpload';
import {
  AUDIO,
  DOCUMENT,
  documentFileProblem,
  IMAGE,
  mediaFileProblem,
  VIDEO,
  type FileProblem,
} from '../startRunSchema';

/** What the member typed, by field key; a yes-or-no answer is `yes` or `no`. */
export type Answers = Readonly<Record<string, string>>;

/** The answers as one start sends them; a file is the upload it was sent as. */
export type FormValues = Record<string, string | { uploadId: string; name: string }>;

const VALUE_KEY = /^values\.(.+)$/;

/** The text each field starts with: `saved` where a schedule already holds an answer, else its default. */
export function initialAnswers(
  fields: readonly WorkflowInputField[],
  saved?: Readonly<Record<string, unknown>>,
): Answers {
  return Object.fromEntries(
    fields.map((field) => {
      const kept = saved?.[field.key];
      if (saved && kept !== undefined && kept !== null && typeof kept !== 'object') {
        return [field.key, String(kept)];
      }
      return [field.key, saved ? '' : (field.defaultValue ?? '')];
    }),
  );
}

/**
 * Every written answer, an emptied one included: the server puts a default only into a field that is left out,
 * so a member who cleared a default is taken at their word.
 */
export function valuesOf(fields: readonly WorkflowInputField[], answers: Answers): FormValues {
  return Object.fromEntries(
    fields
      .filter((field) => field.type !== 'file')
      .map((field) => [field.key, (answers[field.key] ?? '').trim()]),
  );
}

/** The required fields without an answer; the server checks everything else. */
export function missingFields(
  fields: readonly WorkflowInputField[],
  answers: Answers,
  files: Readonly<Record<string, File | undefined>> = {},
): string[] {
  return fields
    .filter(
      (field) =>
        field.required &&
        (field.type === 'file' ? !files[field.key] : (answers[field.key] ?? '').trim() === ''),
    )
    .map((field) => field.key);
}

/** The server's reason for each refused answer, by field key; `prefix` is what stands before `values.`. */
export function answerErrors(error: unknown): Record<string, string> {
  const errors = error instanceof ApiError ? (error.problem?.errors ?? {}) : {};
  return Object.fromEntries(
    Object.entries(errors).flatMap(([path, reason]) => {
      const key = VALUE_KEY.exec(path)?.[1];
      return key ? [[key, reason]] : [];
    }),
  );
}

/** The server read a form this page does not show: it was changed, added or removed since the page loaded. */
export function isFormStale(error: unknown, fields: readonly WorkflowInputField[]): boolean {
  if (!(error instanceof ApiError)) return false;
  const code = error.problem?.code;
  if (code === 'INPUT_FORM_CHANGED') return true;
  if (code !== 'INPUT_FORM_INVALID') return false;
  const refused = Object.keys(answerErrors(error));
  return refused.length === 0 || refused.some((key) => fields.every((field) => field.key !== key));
}

/** What the workflow's first step takes as a file. */
export type FileMode = 'media' | 'image' | 'document';

const dotted = (extensions: readonly string[]) =>
  extensions.map((extension) => `.${extension}`).join(',');

export const FILE_RULES: Record<
  FileMode,
  { accept: string; problem: (file: File) => FileProblem | null }
> = {
  media: {
    accept: dotted([...VIDEO.extensions, ...AUDIO.extensions]),
    problem: mediaFileProblem,
  },
  image: { accept: dotted(IMAGE.extensions), problem: imageFileProblem },
  document: { accept: dotted(DOCUMENT.extensions), problem: documentFileProblem },
};
