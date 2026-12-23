import { ApiError } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import i18n from '../../lib/i18n';
import { problemDetailOf } from '../../lib/problemMessage';

export type BatchRoute =
  | 'create'
  | 'list'
  | 'get'
  | 'rows'
  | 'pause'
  | 'resume'
  | 'cancel'
  | 'retry';

/** What the view does besides showing the text (design D-6, rows S4-1 to S4-20). */
export type BatchEffect =
  | 'none'
  /** Ad Video or an upload-start workflow: hide "Run a batch". */
  | 'hideEntry'
  /** The workflow is gone: error block, no Retry. */
  | 'gone'
  /** The batch is gone: error block with a link to the list, no Retry. */
  | 'batchGone'
  /** The cached batch is stale: read it again and show its current status. */
  | 'refetch'
  /** Starting runs is unavailable now: alert with Retry. */
  | 'retry'
  /** A retry already exists: disable Retry and link to the child batch. */
  | 'alreadyRetried'
  /** The retry would send again what a failed row sent or may have sent: the member confirms first. */
  | 'confirmRepeat'
  /** No failed row is left: remove Retry. */
  | 'removeRetry';

export type BatchField = 'rows' | 'content' | 'name' | 'concurrency';

export const BATCH_FIELDS: readonly BatchField[] = ['rows', 'content', 'name', 'concurrency'];

export interface BatchProblem {
  readonly message: string;
  readonly effect: BatchEffect;
  /** Set when the server named an input field: the text goes under that field. */
  readonly fields: Partial<Record<BatchField, string>>;
  /** The server's own text, shown beside a mapped message that asks for it (S4-8). */
  readonly detail?: string;
  /** Set for a refusal for credits; "Run anyway" only when the call took a body (S4-4, S4-17). */
  readonly credits?: { readonly canAcknowledge: boolean };
  /** The create refused for the five-batch limit: show the link to the list (S4-6). */
  readonly linkToList?: boolean;
  /** The answers of an input form the server refused, in row order. */
  readonly rows?: readonly RowProblem[];
}

/** `row` counts from 1; `field` is the key of the refused answer, undefined when the whole row is unreadable. */
export interface RowProblem {
  readonly row: number;
  readonly field: string | undefined;
  readonly reason: string;
}

const ROW_KEY = /^rows\[(\d+)\](?:\.values\.(.+))?$/;

function rowProblems(error: ApiError): RowProblem[] {
  return Object.entries(error.problem?.errors ?? {})
    .flatMap(([path, reason]) => {
      const match = ROW_KEY.exec(path);
      return match ? [{ row: Number(match[1]) + 1, field: match[2], reason }] : [];
    })
    .sort((a, b) => a.row - b.row);
}

const STEP_KEY = /^step(\d+)$/;

function problem(
  t: TFunction,
  key: string,
  effect: BatchEffect = 'none',
  extra: Partial<Pick<BatchProblem, 'detail' | 'credits' | 'linkToList'>> = {},
  values: Record<string, unknown> = {},
): BatchProblem {
  return { message: t(`batches.errors.${key}`, values), effect, fields: {}, ...extra };
}

function firstFailingStep(error: ApiError): number | undefined {
  const steps = Object.keys(error.problem?.errors ?? {}).flatMap((key) => {
    const step = STEP_KEY.exec(key)?.[1];
    return step ? [Number(step)] : [];
  });
  return steps.length > 0 ? Math.min(...steps) : undefined;
}

function balanceOf(error: ApiError): number | null {
  const value: unknown = error.problem ? (error.problem as Record<string, unknown>).balance : undefined;
  return typeof value === 'number' && Number.isFinite(value) ? value : null;
}

function badRequest(error: ApiError, route: BatchRoute, t: TFunction): BatchProblem | undefined {
  if (route !== 'create') return undefined;
  const errors = error.problem?.errors ?? {};
  const named = BATCH_FIELDS.filter((field) => field in errors);
  if (named.length === 0) return problem(t, 'adVideo', 'hideEntry');
  const fields = Object.fromEntries(
    named.map((field) => [field, errors[field]?.trim() || t(`batches.errors.field.${field}`)]),
  ) as Partial<Record<BatchField, string>>;
  return { message: fields[named[0] as BatchField] ?? '', effect: 'none', fields };
}

function notFound(route: BatchRoute, t: TFunction): BatchProblem {
  // 404 carries no code: create is the only route that reads the workflow alone (S4-5); every route
  // that names a batch answers 404 for the batch (S4-10), a retry included.
  return route === 'create'
    ? problem(t, 'workflowGone', 'gone')
    : problem(t, 'batchGone', 'batchGone');
}

/**
 * What the caller knows that the answer does not say. Every 409 of the batch routes carries no
 * `code`, so a retry's three 409s (`notFinished`, `alreadyRetried`, `tooManyActive`) are told apart
 * by the batch itself and never by the server text.
 */
export interface BatchContext {
  /** The current status label of the batch, for "This batch is now {{status}}." (S4-11 to S4-13). */
  readonly status?: string;
  /** False while the cached batch has no `finishedAt`: a retry 409 then means `notFinished` (S4-14). */
  readonly finished?: boolean;
  /** True when a batch whose `parentBatchId` is this one exists: a retry 409 then means `alreadyRetried` (S4-15). */
  readonly childFound?: boolean;
}

function conflict(route: BatchRoute, t: TFunction, ctx: BatchContext): BatchProblem | undefined {
  if (route === 'create') return problem(t, 'tooManyActive', 'none', { linkToList: true });
  if (route === 'pause' || route === 'resume' || route === 'cancel') {
    return problem(t, 'stateChanged', 'refetch', {}, { status: ctx.status ?? '' });
  }
  if (route === 'retry') {
    if (ctx.finished === false) return problem(t, 'notFinished', 'refetch');
    return ctx.childFound === true
      ? problem(t, 'alreadyRetried', 'alreadyRetried')
      : problem(t, 'tooManyActive', 'none', { linkToList: true });
  }
  return undefined;
}

function unprocessable(error: ApiError, route: BatchRoute, t: TFunction): BatchProblem | undefined {
  if (route !== 'create' && route !== 'retry') return undefined;
  const code = error.problem?.code;
  const detail = problemDetailOf(error);
  const extra = detail ? { detail } : {};
  if (code === 'DELIVERY_REPEAT_UNCONFIRMED') return problem(t, 'repeat', 'confirmRepeat', extra);
  if (code === 'workflow.batch.noFailedRows') return problem(t, 'noFailedRows', 'removeRetry');
  if (code === 'workflow.batch.textInputOnly') return problem(t, 'textInputOnly', 'hideEntry');
  if (code === 'WORKFLOW_INCOMPLETE') {
    const step = firstFailingStep(error);
    return step === undefined
      ? problem(t, 'incompleteNoStep', 'none', extra)
      : problem(t, 'incomplete', 'none', extra, { n: step });
  }
  if (code === 'CONNECTOR_STEP_NOT_OWNER') return problem(t, 'connectorNotOwner', 'none', extra);
  const rows = code === 'INPUT_FORM_INVALID' ? rowProblems(error) : [];
  if (rows.length > 0) return { ...problem(t, 'formRows'), rows };
  return undefined;
}

/**
 * Maps a refused batch call to its text and follow-up. 404, 409 and 503 carry no `code`, so they
 * are read by status and route; 400 by the `errors` field names; 402 and 422 by `code`. A status
 * with no row shows the server detail, else the generic failure. Never branches on the text of
 * `detail`. `ctx` carries what the caller knows about the batch (see `BatchContext`).
 */
export function batchProblem(
  error: unknown,
  route: BatchRoute,
  t: TFunction = i18n.t,
  ctx: BatchContext = {},
): BatchProblem {
  if (!(error instanceof ApiError)) return problem(t, 'failed');

  switch (error.status) {
    case 400: {
      const mapped = badRequest(error, route, t);
      if (mapped) return mapped;
      return problem(t, 'failed');
    }
    case 402:
      if (error.problem?.code === 'INSUFFICIENT_CREDITS' && (route === 'create' || route === 'retry')) {
        // A retry takes no cost confirmation, so only the top-up link is offered there (S4-17).
        return problem(t, 'credits', 'none', {
          credits: { canAcknowledge: route === 'create' && (balanceOf(error) ?? 0) > 0 },
        });
      }
      break;
    case 404:
      return notFound(route, t);
    case 409: {
      const mapped = conflict(route, t, ctx);
      if (mapped) return mapped;
      break;
    }
    case 422: {
      const mapped = unprocessable(error, route, t);
      if (mapped) return mapped;
      break;
    }
    case 503:
      if (route === 'create' || route === 'retry') return problem(t, 'executionDisabled', 'retry');
      return problem(t, 'failed');
    default:
      break;
  }
  if (error.status >= 500) return problem(t, 'failed');
  return { message: problemDetailOf(error) ?? t('batches.errors.failed'), effect: 'none', fields: {} };
}
