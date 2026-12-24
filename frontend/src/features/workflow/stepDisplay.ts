import type { RunStepResponse } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import { formatDateTime, formatNumber } from '../../lib/format';
import type { Locale } from '../../lib/i18n';

export type StepState =
  'pending' | 'waiting' | 'running' | 'completed' | 'error' | 'stopped' | 'skipped' | 'needs-you';
export type EdgeState = 'done' | 'active' | 'broken' | 'pending';

/** The member's own pick, with the run status and the step waiting for approval at that moment. */
export interface StepChoice {
  stepId: string;
  runStatus: string | undefined;
  needsYouId: string | undefined;
}

/** A step's identity: its id, else a value unique to its position, so keys and ids never collide. */
export function stepKey(step: Pick<RunStepResponse, 'id' | 'stepOrder'>): string {
  return step.id ?? `order-${step.stepOrder}`;
}

const STATE_WORD_KEYS: Record<StepState, string> = {
  pending: 'workflow.step.state.pending',
  waiting: 'workflow.step.state.waiting',
  running: 'workflow.step.state.running',
  completed: 'workflow.step.state.completed',
  error: 'workflow.step.state.error',
  stopped: 'workflow.step.state.stopped',
  skipped: 'workflow.step.state.skipped',
  'needs-you': 'workflow.step.state.needsYou',
};

export function stateWord(state: StepState, t: TFunction): string {
  return t(STATE_WORD_KEYS[state]);
}

const CHECKPOINT = 'APPROVAL_CHECKPOINT';
const QA_REVIEW = 'qa.review';

/** The step types that pause a run for a member's decision. */
export const HUMAN_STEP_TYPES: ReadonlySet<string> = new Set([CHECKPOINT, QA_REVIEW]);

const LABEL_KEYS: Record<string, string> = {
  probe: 'workflow.step.label.probe',
  extract_audio: 'workflow.step.label.extract_audio',
  'fixed.text': 'workflow.step.label.fixed_text',
  'text.validate': 'workflow.step.label.text_validate',
  load_template: 'workflow.step.label.load_template',
  save_template: 'workflow.step.label.save_template',
  'data_store.set': 'workflow.step.label.data_store_set',
  'document.read': 'workflow.step.label.document_read',
  'xlsx.export': 'workflow.step.label.xlsx_export',
  'docx.export': 'workflow.step.label.docx_export',
  'pdf.export': 'workflow.step.label.pdf_export',
  'csv.export': 'workflow.step.label.csv_export',
  'table.compute': 'workflow.step.label.table_compute',
  'table.chart': 'workflow.step.label.table_chart',
  'telegram.deliver': 'workflow.step.label.telegram_deliver',
  'email.deliver': 'workflow.step.label.email_deliver',
  'slack.deliver': 'workflow.step.label.slack_deliver',
  [CHECKPOINT]: 'workflow.step.label.review',
  [QA_REVIEW]: 'workflow.step.label.qaReview',
  generate_script: 'workflow.step.label.generate_script',
  generate_storyboard: 'workflow.step.label.generate_storyboard',
  generate_speech: 'workflow.step.label.generate_speech',
  generate_keyframe: 'workflow.step.label.generate_keyframe',
  generate_video: 'workflow.step.label.generate_video',
  lipsync_video: 'workflow.step.label.lipsync_video',
  render_video: 'workflow.step.label.render_video',
  inspect: 'workflow.step.label.inspect',
  contact_sheet: 'workflow.step.label.contact_sheet',
  detect_shots: 'workflow.step.label.detect_shots',
  still: 'workflow.step.label.still',
  flip: 'workflow.step.label.flip',
  reframe: 'workflow.step.label.reframe',
  derive: 'workflow.step.label.derive',
  grade_match: 'workflow.step.label.grade_match',
  concat_video: 'workflow.step.label.concat_video',
  caption_burn: 'workflow.step.label.caption_burn',
  clean_overlay: 'workflow.step.label.clean_overlay',
  evaluate_cv: 'workflow.step.label.evaluate_cv',
  recommend_jobs: 'workflow.step.label.recommend_jobs',
  transcribe: 'workflow.step.label.transcribe',
  translate: 'workflow.step.label.translate',
  separate_audio: 'workflow.step.label.separate_audio',
  tts: 'workflow.step.label.tts',
  compose_sales_dub: 'workflow.step.label.compose_sales_dub',
};

type StepIdentity = Pick<RunStepResponse, 'id' | 'stepOrder' | 'type'>;

/** The id of the element holding a node's name, so the detail panel can be labelled by it. */
export const stepNameId = (stepId: string) => `pipeline-name-${stepId}`;

/** Resolves a member-facing step label, numbering repeated `generate_video` scenes and using Ad Video script review wording when flagged. */
export function stepLabel(
  step: StepIdentity,
  t: TFunction,
  steps?: readonly StepIdentity[],
  isAdVideo = false,
): string {
  if (step.type === CHECKPOINT && isAdVideo) {
    const prev =
      steps && step.stepOrder !== undefined
        ? steps.find((s) => s.stepOrder === step.stepOrder! - 1)
        : undefined;
    if (prev?.type === 'generate_keyframe') {
      return t('workflow.step.label.reviewKeyframe');
    }
    return t('workflow.step.label.reviewScript');
  }
  if (step.type === 'generate_video' && steps) {
    const videoSteps = steps.filter((s) => s.type === 'generate_video');
    if (videoSteps.length > 1) {
      const idx = videoSteps.findIndex((s) =>
        step.id && s.id ? s.id === step.id : s.stepOrder === step.stepOrder,
      );
      if (idx >= 0) {
        return t('workflow.step.label.generate_video_numbered', { n: idx + 1 });
      }
    }
  }
  const key = LABEL_KEYS[step.type ?? ''];
  return key ? t(key) : t('workflow.step.fallback', { order: step.stepOrder });
}

const CODE_NAME = /^[a-z0-9]+(_[a-z0-9]+)+$/;

/** A step's own name, or its type label when it has none or the name is a code such as `check_video`. */
export function stepName(
  step: StepIdentity & { name?: string },
  t: TFunction,
  steps?: readonly StepIdentity[],
): string {
  return step.name && !CODE_NAME.test(step.name) ? step.name : stepLabel(step, t, steps);
}

/** Formats non-negative elapsed seconds into `MM:SS` (or `H:MM:SS` beyond an hour). */
export function formatElapsedClock(totalSeconds: number): string {
  const clamped = Math.max(0, Math.floor(totalSeconds));
  const hours = Math.floor(clamped / 3600);
  const mins = Math.floor((clamped % 3600) / 60);
  const secs = clamped % 60;
  const pad = (n: number) => String(n).padStart(2, '0');
  return hours > 0 ? `${hours}:${pad(mins)}:${pad(secs)}` : `${pad(mins)}:${pad(secs)}`;
}

/** Computes whole elapsed seconds between ISO timestamps, falling back to `nowMs` when ongoing. */
export function computeElapsedSeconds(
  startedAt: string | undefined,
  finishedAt: string | undefined,
  nowMs: number,
): number | null {
  if (!startedAt) return null;
  const start = Date.parse(startedAt);
  if (Number.isNaN(start)) return null;
  const end = finishedAt ? Date.parse(finishedAt) : nowMs;
  if (Number.isNaN(end)) return null;
  return Math.max(0, Math.floor((end - start) / 1000));
}

/** The step a waiting run is paused on: its first pending human step (checkpoint or QA review). */
export function needsYouStep(
  steps: readonly RunStepResponse[],
  runStatus: string | undefined,
): RunStepResponse | undefined {
  if (runStatus !== 'waiting_approval') {
    return undefined;
  }
  return steps.find(
    (step) => HUMAN_STEP_TYPES.has(step.type ?? '') && (step.status ?? 'pending') === 'pending',
  );
}

/** Whether a review was approved; a rejected one ends in error. */
export function reviewApproved(steps: readonly RunStepResponse[]): boolean {
  return steps.some((step) => step.type === CHECKPOINT && step.status === 'completed');
}

export function stepState(
  step: RunStepResponse,
  steps: readonly RunStepResponse[],
  runStatus: string | undefined,
): StepState {
  const waitingOn = needsYouStep(steps, runStatus);
  if (waitingOn && stepKey(waitingOn) === stepKey(step)) {
    return 'needs-you';
  }
  switch (step.status) {
    case 'running':
      return step.pickedUpAt ? 'running' : 'waiting';
    case 'error':
      return step.errorCode === 'sibling_failed' ||
        step.errorCode === 'run_cancelled' ||
        runStatus === 'cancelled'
        ? 'stopped'
        : 'error';
    case 'completed':
    case 'skipped':
      return step.status;
    default:
      return 'pending';
  }
}

export function edgeState(from: RunStepResponse, to: RunStepResponse): EdgeState {
  if (from.status === 'completed' && to.status === 'completed') {
    return 'done';
  }
  if (to.status === 'running') {
    return 'active';
  }
  return from.status === 'error' && from.errorCode !== 'run_cancelled' ? 'broken' : 'pending';
}

export function defaultStep(
  steps: readonly RunStepResponse[],
  runStatus: string | undefined,
): RunStepResponse | undefined {
  return (
    needsYouStep(steps, runStatus) ??
    steps.find(
      (step) =>
        step.status === 'error' &&
        step.errorCode !== 'sibling_failed' &&
        step.errorCode !== 'run_cancelled',
    ) ??
    steps.find((step) => step.status === 'error') ??
    steps.find((step) => step.status === 'running') ??
    steps.filter((step) => step.status === 'completed').at(-1) ??
    steps[0]
  );
}

/** The pick id of the run input on the run canvas, which is no step of the run. */
export const RUN_INPUT_KEY = 'run-input';

/**
 * Whether the pick no longer applies: its step left the run (the run input never does), the run
 * waits on another approval step than at the pick, or the run ended in error after a pick made
 * under another status.
 */
export function choiceTakenBack(
  steps: readonly RunStepResponse[],
  runStatus: string | undefined,
  choice: StepChoice,
): boolean {
  if (choice.stepId !== RUN_INPUT_KEY && !steps.some((step) => stepKey(step) === choice.stepId)) {
    return true;
  }
  if (runStatus === 'waiting_approval') {
    const waitingOn = needsYouStep(steps, runStatus);
    return (waitingOn && stepKey(waitingOn)) !== choice.needsYouId;
  }
  return runStatus === 'error' && choice.runStatus !== runStatus;
}

/** Whether the member's pick is the run input and still applies; the step shown is then the default. */
export function inputPicked(
  steps: readonly RunStepResponse[],
  runStatus: string | undefined,
  choice: StepChoice | undefined,
): boolean {
  return choice?.stepId === RUN_INPUT_KEY && !choiceTakenBack(steps, runStatus, choice);
}

export function selectedStep(
  steps: readonly RunStepResponse[],
  runStatus: string | undefined,
  choice: StepChoice | undefined,
): RunStepResponse | undefined {
  const picked =
    choice && !choiceTakenBack(steps, runStatus, choice)
      ? steps.find((step) => stepKey(step) === choice.stepId)
      : undefined;
  return picked ?? defaultStep(steps, runStatus);
}

/** Formats an ISO date string as a time of day (HH:MM:SS) in the given language's conventions. */
export function formatTime(iso: string | undefined, locale: Locale): string | null {
  if (!iso) {
    return null;
  }
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) {
    return null;
  }
  return formatDateTime(date, locale, { hour: '2-digit', minute: '2-digit', second: '2-digit' });
}

/**
 * Rounded by `toFixed` (Intl rounds 0.35 up, `toFixed` down) and grouped in vi only, so English
 * keeps the output it always had ("11.3s", "3600s").
 */
function plain(value: number, locale: Locale, fractionDigits = 0): string {
  return formatNumber(Number(value.toFixed(fractionDigits)), locale, {
    useGrouping: locale === 'vi',
    minimumFractionDigits: fractionDigits,
    maximumFractionDigits: fractionDigits,
  });
}

function shortSeconds(s: number, t: TFunction, locale: Locale): string {
  return t('common.units.secondsShort', {
    value: Number.isInteger(s) ? plain(s, locale) : plain(s, locale, 1),
  });
}

/** A length of time in the given language: seconds below a minute ("42s"), else "1m 20s" or "2m". */
export function formatSeconds(seconds: number, t: TFunction, locale: Locale): string {
  if (seconds < 60) {
    return shortSeconds(seconds, t, locale);
  }
  const mins = Math.floor(seconds / 60);
  const remSecs = Math.round(seconds % 60);
  return remSecs > 0
    ? t('common.units.minutesSeconds', {
        minutes: plain(mins, locale),
        seconds: plain(remSecs, locale),
      })
    : t('common.units.minutes', { value: plain(mins, locale) });
}

function durationFromTimestamps(
  startedAt: string | undefined,
  finishedAt: string | undefined,
  t: TFunction,
  locale: Locale,
): string | null {
  if (!startedAt || !finishedAt) return null;
  const start = new Date(startedAt).getTime();
  const end = new Date(finishedAt).getTime();
  if (Number.isNaN(start) || Number.isNaN(end) || end < start) return null;
  const ms = end - start;
  const s = ms / 1000;
  return s < 0.1
    ? t('common.units.milliseconds', { value: plain(ms, locale) })
    : formatSeconds(s, t, locale);
}

function durationFromOutput(
  output: string | undefined,
  t: TFunction,
  locale: Locale,
): string | null {
  if (!output) return null;
  try {
    const report: unknown = JSON.parse(output);
    if (!report || typeof report !== 'object') return null;
    const r = report as Record<string, unknown>;
    if (typeof r.durationMs === 'number') return shortSeconds(r.durationMs / 1000, t, locale);
    if (typeof r.durationSeconds === 'number') return shortSeconds(r.durationSeconds, t, locale);
    if (typeof r.duration === 'string') return r.duration;
  } catch {
    // not a json report
  }
  return null;
}

/**
 * Execution duration of a step in the given language (e.g. "11.3s", "1m 20s"), from its timestamps,
 * else from the duration its output report carries.
 */
export function stepDuration(step: RunStepResponse, t: TFunction, locale: Locale): string | null {
  return (
    durationFromTimestamps(step.startedAt, step.finishedAt, t, locale) ??
    durationFromOutput(step.output, t, locale)
  );
}
