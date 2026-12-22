import type { CreateBatchRequest } from '@flow-cortex/api-client';

/** The limits the server enforces on `POST /workflows/{id}/batches`; checked here so a refused body is never sent. */
export const MAX_ROWS = 500;
export const MAX_ROW_CHARS = 10_000;
export const MAX_CONTENT_CHARS = 2_000_000;
export const MAX_NAME_CHARS = 200;
export const MIN_CONCURRENCY = 1;
export const MAX_CONCURRENCY = 10;
/** A member may hold this many unfinished batches (server rule `workflow.batch.tooManyActive`). */
export const MAX_UNFINISHED_BATCHES = 5;

export type BatchFileFormat = 'csv' | 'json' | 'jsonl';

/** The reason a body was not built; each maps to one `batches.rules.*` text. */
export type InputProblem =
  | { readonly kind: 'noRows' }
  | { readonly kind: 'tooManyRows' }
  | { readonly kind: 'rowTooLong'; readonly row: number }
  | { readonly kind: 'contentTooLong' }
  | { readonly kind: 'noContent' }
  | { readonly kind: 'fileFormat' }
  | { readonly kind: 'nameTooLong' }
  | { readonly kind: 'concurrency' };

export type BatchInput =
  | { readonly mode: 'paste'; readonly text: string }
  | {
      readonly mode: 'file';
      readonly content: string;
      readonly fileName: string;
      readonly skipFirstLine: boolean;
    };

export interface BatchOptions {
  readonly name: string;
  readonly concurrency: number;
  readonly acknowledgeCost: boolean;
}

export type BodyResult =
  | { readonly ok: true; readonly body: CreateBatchRequest }
  | { readonly ok: false; readonly problem: InputProblem };

/** One row per non-empty line; a line of only whitespace counts as empty. Text of a kept line is sent as typed. */
export function parsePastedRows(text: string): string[] {
  return text.split(/\r?\n/).filter((line) => line.trim() !== '');
}

/** `csv`, `json` or `jsonl` from the extension of a file name (any case), or `undefined`. */
export function formatOfFile(fileName: string): BatchFileFormat | undefined {
  const dot = fileName.lastIndexOf('.');
  const extension = dot < 0 ? '' : fileName.slice(dot + 1).toLowerCase();
  return extension === 'csv' || extension === 'json' || extension === 'jsonl' ? extension : undefined;
}

function optionsProblem(options: BatchOptions): InputProblem | undefined {
  if (options.name.length > MAX_NAME_CHARS) return { kind: 'nameTooLong' };
  const { concurrency } = options;
  if (!Number.isInteger(concurrency) || concurrency < MIN_CONCURRENCY || concurrency > MAX_CONCURRENCY) {
    return { kind: 'concurrency' };
  }
  return undefined;
}

function rowsProblem(rows: readonly string[]): InputProblem | undefined {
  if (rows.length === 0) return { kind: 'noRows' };
  if (rows.length > MAX_ROWS) return { kind: 'tooManyRows' };
  const long = rows.findIndex((row) => row.length > MAX_ROW_CHARS);
  return long < 0 ? undefined : { kind: 'rowTooLong', row: long + 1 };
}

function common(options: BatchOptions): CreateBatchRequest {
  const name = options.name.trim();
  return {
    ...(name === '' ? {} : { name }),
    concurrency: options.concurrency,
    ...(options.acknowledgeCost ? { acknowledgeCost: true } : {}),
  };
}

/**
 * The create body for the pasted rows or the uploaded file, holding exactly one of `rows` and
 * `content`, or the first rule it breaks. The server repeats every check; these only keep a
 * refused body from being sent.
 */
export function buildBatchBody(input: BatchInput, options: BatchOptions): BodyResult {
  const optionProblem = optionsProblem(options);
  if (optionProblem) return { ok: false, problem: optionProblem };

  if (input.mode === 'paste') {
    const rows = parsePastedRows(input.text);
    const problem = rowsProblem(rows);
    if (problem) return { ok: false, problem };
    return { ok: true, body: { ...common(options), rows } };
  }

  const format = formatOfFile(input.fileName);
  if (!format) return { ok: false, problem: { kind: 'fileFormat' } };
  if (input.content.length > MAX_CONTENT_CHARS) return { ok: false, problem: { kind: 'contentTooLong' } };
  if (input.content.trim() === '') return { ok: false, problem: { kind: 'noContent' } };
  return {
    ok: true,
    body: {
      ...common(options),
      content: input.content,
      format,
      ...(input.skipFirstLine ? { skipFirstLine: true } : {}),
    },
  };
}
