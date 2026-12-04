import { ApiError } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import i18n from '../../../lib/i18n';
import { problemDetailOf } from '../../../lib/problemMessage';

export type VersionRoute =
  | 'list'
  | 'read'
  | 'save'
  | 'rename'
  | 'rollback'
  | 'hotfix'
  | 'setPublished'
  | 'diff'
  | 'pin'
  | 'unpin';

/** What the panel does besides showing the text (design D-6, rows S2-1 to S2-14). */
export type VersionEffect =
  | 'none'
  /** The workflow is gone: error block with a link to the list, no Retry. */
  | 'gone'
  /** Ownership changed: refetch the workflow so the write controls hide. */
  | 'refetchWorkflow'
  /** A built-in workflow: remove the panel. */
  | 'removePanel'
  /** The list is stale. */
  | 'refetchList'
  /** The caller is the owner: hide Pin. */
  | 'hidePin'
  /** The caller is not the owner: drop the `draft` option. */
  | 'dropDraft';

export type VersionField = 'changelog' | 'note' | 'reason';

export interface VersionProblem {
  readonly message: string;
  readonly effect: VersionEffect;
  /** Set when the server named an input field: the text goes under that field. */
  readonly fields: Partial<Record<VersionField, string>>;
}

/** What the request knew that the answer does not say (404 and 422 carry no `code`). */
export interface VersionProblemContext {
  /** The caller owned the workflow when it pinned: an `errors.version` refusal is then the owner-pin rule. */
  readonly owned?: boolean;
  /** The diff sides asked for. */
  readonly sides?: readonly string[];
}

const FIELDS: readonly VersionField[] = ['changelog', 'note', 'reason'];

const WRITES: readonly VersionRoute[] = ['save', 'rename', 'rollback', 'hotfix', 'setPublished'];

function problem(
  t: TFunction,
  key: string,
  effect: VersionEffect = 'none',
  fields: VersionProblem['fields'] = {},
): VersionProblem {
  return { message: t(`versions.errors.${key}`), effect, fields };
}

function notFound(route: VersionRoute, ctx: VersionProblemContext, t: TFunction): VersionProblem {
  if (route === 'diff') {
    return ctx.sides?.includes('published')
      ? problem(t, 'noPublished')
      : problem(t, 'versionGone', 'refetchList');
  }
  if (route === 'read' || route === 'rename' || route === 'rollback') {
    return problem(t, 'versionGone', 'refetchList');
  }
  return problem(t, 'workflowGone', 'gone');
}

function unprocessable(
  error: ApiError,
  route: VersionRoute,
  ctx: VersionProblemContext,
  t: TFunction,
): VersionProblem | undefined {
  const errors = error.problem?.errors ?? {};
  if (route === 'rename' && 'source' in errors) return problem(t, 'notRenameable');
  if ((route === 'rollback' || route === 'pin') && 'version' in errors) {
    return route === 'pin' && ctx.owned
      ? problem(t, 'ownerPin', 'hidePin')
      : problem(t, 'notInWorkflow', 'refetchList');
  }
  if (route === 'setPublished' && 'versionId' in errors) {
    return problem(t, 'notInWorkflow', 'refetchList');
  }
  return undefined;
}

/**
 * Maps a refused version call to its text and follow-up. 403, 404 and 409 carry no `code`, so they
 * are read by status and route (plus what the request knew, `ctx`); 400 and 422 are read by the
 * `errors` field names. A status with no row shows the server detail, else the generic failure.
 */
export function versionProblem(
  error: unknown,
  route: VersionRoute,
  t: TFunction = i18n.t,
  ctx: VersionProblemContext = {},
): VersionProblem {
  if (!(error instanceof ApiError) || error.status >= 500) return problem(t, 'failed');

  switch (error.status) {
    case 404:
      return notFound(route, ctx, t);
    case 403:
      if (route === 'diff') return problem(t, 'draftOwnerOnly', 'dropDraft');
      if (WRITES.includes(route)) return problem(t, 'notOwner', 'refetchWorkflow');
      break;
    case 409:
      if (WRITES.includes(route)) return problem(t, 'readOnly', 'removePanel');
      break;
    case 422: {
      const mapped = unprocessable(error, route, ctx, t);
      if (mapped) return mapped;
      break;
    }
    case 400: {
      if (route === 'diff') return problem(t, 'sideInvalid');
      if (route === 'list') return problem(t, 'failed');
      const named = FIELDS.filter((field) => field in (error.problem?.errors ?? {}));
      if (named.length > 0) {
        const text = t('versions.errors.tooLong');
        return {
          message: text,
          effect: 'none',
          fields: Object.fromEntries(named.map((field) => [field, text])),
        };
      }
      break;
    }
    default:
      break;
  }
  return {
    message: problemDetailOf(error) ?? t('versions.errors.failed'),
    effect: 'none',
    fields: {},
  };
}
