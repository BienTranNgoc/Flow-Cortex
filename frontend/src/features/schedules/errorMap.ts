import { ApiError } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import i18n from '../../lib/i18n';
import { problemDetailOf } from '../../lib/problemMessage';

export type ScheduleRoute =
  | 'read'
  | 'save'
  | 'delete'
  | 'pause'
  | 'resume'
  | 'runNow'
  | 'fires'
  | 'list';

/** What the panel does besides showing the text (design D-6, rows S3-1 to S3-13). */
export type ScheduleEffect =
  | 'none'
  /** The caller has no schedule yet: show the empty form, no alert. */
  | 'empty'
  /** The workflow is gone: error block, no Retry. */
  | 'gone'
  /** The cached schedule is stale: read it again. */
  | 'refetch'
  /** Product Video starts from its own page: remove the panel. */
  | 'hidePanel'
  /** The workflow starts from an uploaded file: hide the form. */
  | 'hideForm'
  /** The switch is off: remove the schedule UI and read the features again. */
  | 'turnedOff'
  /** Running is unavailable now: alert with Retry. */
  | 'retry';

export type ScheduleField = 'frequency' | 'dayOfWeek' | 'dayOfMonth' | 'time' | 'timezone' | 'input';

export interface ScheduleProblem {
  readonly message: string;
  readonly effect: ScheduleEffect;
  /** Set when the server named an input field: the text goes under that field. */
  readonly fields: Partial<Record<ScheduleField, string>>;
  /** The server's own text, shown beside a mapped message that asks for it (S3-7, S3-8). */
  readonly detail?: string;
  /** Set for a run-now refused for credits (S3-9). */
  readonly credits?: { readonly canAcknowledge: boolean };
}

export const SCHEDULE_FIELDS: readonly ScheduleField[] = [
  'frequency',
  'dayOfWeek',
  'dayOfMonth',
  'time',
  'timezone',
  'input',
];

/** The routes that can only be refused with 503 `feature.turnedOff`; the others may also be refused because running is disabled. */
const TURNED_OFF_ONLY: readonly ScheduleRoute[] = ['read', 'delete', 'pause', 'list', 'fires'];

const STEP_KEY = /^step(\d+)$/;

function problem(
  t: TFunction,
  key: string,
  effect: ScheduleEffect = 'none',
  extra: Partial<Pick<ScheduleProblem, 'detail' | 'credits'>> = {},
): ScheduleProblem {
  return { message: t(`schedules.errors.${key}`), effect, fields: {}, ...extra };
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

function notFound(route: ScheduleRoute, t: TFunction): ScheduleProblem {
  switch (route) {
    case 'read':
      return { message: t('schedules.none'), effect: 'empty', fields: {} };
    case 'delete':
    case 'pause':
    case 'resume':
    case 'runNow':
      return problem(t, 'scheduleGone', 'refetch');
    default:
      return problem(t, 'workflowGone', 'gone');
  }
}

function badRequest(error: ApiError, route: ScheduleRoute, t: TFunction): ScheduleProblem | undefined {
  if (route !== 'save' && route !== 'read') return undefined;
  const errors = error.problem?.errors ?? {};
  const named = SCHEDULE_FIELDS.filter((field) => field in errors);
  if (named.length === 0) return problem(t, 'productVideo', 'hidePanel');
  const fields = Object.fromEntries(
    named.map((field) => [field, errors[field]?.trim() || t(`schedules.errors.field.${field}`)]),
  ) as Partial<Record<ScheduleField, string>>;
  return { message: fields[named[0] as ScheduleField] ?? '', effect: 'none', fields };
}

function unprocessable(error: ApiError, route: ScheduleRoute, t: TFunction): ScheduleProblem | undefined {
  const code = error.problem?.code;
  const detail = problemDetailOf(error);
  const extra = detail ? { detail } : {};
  if (code === 'WORKFLOW_INCOMPLETE' && ['save', 'resume', 'runNow'].includes(route)) {
    const step = firstFailingStep(error);
    return {
      message:
        step === undefined
          ? t('schedules.errors.incompleteNoStep')
          : t('schedules.errors.incomplete', { n: step }),
      effect: 'none',
      fields: {},
      ...extra,
    };
  }
  if (code === 'CONNECTOR_STEP_NOT_OWNER' && ['save', 'resume', 'runNow'].includes(route)) {
    return problem(t, 'connectorNotOwner', 'none', extra);
  }
  // `workflow.schedule.textInputOnly` is a 422 with a null code (design D-6, S3-6).
  if (code === undefined && (route === 'save' || route === 'resume')) {
    return problem(t, 'textInputOnly', 'hideForm');
  }
  return undefined;
}

/**
 * Maps a refused schedule call to its text and follow-up. 400, 404 and 503 carry no `code`, so they
 * are read by status, route and `errors` field names; 402 and 422 are read by `code`. A status with
 * no row shows the server detail, else the generic failure. Never branches on the text of `detail`.
 */
export function scheduleProblem(
  error: unknown,
  route: ScheduleRoute,
  t: TFunction = i18n.t,
): ScheduleProblem {
  if (!(error instanceof ApiError)) return problem(t, 'failed');

  switch (error.status) {
    case 400: {
      const mapped = badRequest(error, route, t);
      if (mapped) return mapped;
      if (route === 'list' || route === 'fires') return problem(t, 'failed');
      break;
    }
    case 402:
      if (route === 'runNow' && error.problem?.code === 'INSUFFICIENT_CREDITS') {
        return problem(t, 'credits', 'none', {
          credits: { canAcknowledge: (balanceOf(error) ?? 0) > 0 },
        });
      }
      break;
    case 404:
      return notFound(route, t);
    case 422: {
      const mapped = unprocessable(error, route, t);
      if (mapped) return mapped;
      break;
    }
    case 503:
      return TURNED_OFF_ONLY.includes(route)
        ? problem(t, 'turnedOff', 'turnedOff')
        : problem(t, 'executionDisabled', 'retry');
    default:
      break;
  }
  if (error.status >= 500) return problem(t, 'failed');
  return { message: problemDetailOf(error) ?? t('schedules.errors.failed'), effect: 'none', fields: {} };
}
