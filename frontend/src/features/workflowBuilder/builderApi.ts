import {
  addStep,
  ApiError,
  authHeaders,
  createWorkflow,
  deleteWorkflow,
  deleteWorkflowStep,
  diffWorkflowVersions,
  getStepTypes,
  getWorkflowEstimate,
  getWorkflowGraph,
  getWorkflowReadiness,
  reorderWorkflowSteps,
  setWorkflowInputForm,
  unwrap,
  updateStep,
  updateWorkflow,
} from '@flow-cortex/api-client';
import type {
  CreateStepRequest,
  CreateWorkflowRequest,
  UpdateStepRequest,
  UpdateWorkflowRequest,
  WorkflowEstimate,
  WorkflowInputField,
  WorkflowVersionDiffResponse,
} from '@flow-cortex/api-client';

/** A step's settings as the server reads and writes them: a JSON object. */
export type StepConfig = Record<string, unknown>;

/** `''` clears the settings. */
export type StepConfigEdit = StepConfig | '';

export interface StepCreateBody {
  type: string;
  name?: string;
  inputRef?: string;
  config?: StepConfig;
  /** The order the new step takes, 1 to the step count plus one; absent appends. */
  position?: number;
}

/** The changed keys of a step edit; `type` is never part of it. */
export interface StepEditBody {
  name?: string;
  inputRef?: string;
  config?: StepConfigEdit;
}

export interface StoredStep {
  name?: string;
  inputRef?: string | null;
  config?: unknown;
}

export type StepEditFields = StepEditBody;

/** A served step's settings as an object: the wire holds an object although the generated type says string. */
export function storedConfig(step: { config?: unknown }): StepConfig | null {
  const value = step.config;
  if (value && typeof value === 'object' && !Array.isArray(value)) return value as StepConfig;
  return null;
}

/**
 * The server reads `config` as a JSON object (`UpdateStepRequest` holds a `JsonNode`) but the generated
 * client types it as `string`; this is the one place that bridges the two.
 */
function withWireConfig<T extends { config?: StepConfigEdit | undefined }>(
  body: T,
): Omit<T, 'config'> & { config?: string } {
  const { config, ...rest } = body;
  return config === undefined ? rest : { ...rest, config: config as unknown as string };
}

function sameJson(a: unknown, b: unknown): boolean {
  if (Object.is(a, b)) return true;
  if (typeof a !== 'object' || typeof b !== 'object' || a === null || b === null) return false;
  if (Array.isArray(a) !== Array.isArray(b)) return false;
  const left = a as Record<string, unknown>;
  const right = b as Record<string, unknown>;
  const keys = Object.keys(left);
  return (
    keys.length === Object.keys(right).length &&
    keys.every((key) => Object.hasOwn(right, key) && sameJson(left[key], right[key]))
  );
}

/** Only the keys that differ from the stored step, or `null` when nothing changed. */
export function stepEditBody(stored: StoredStep, next: StepEditFields): StepEditBody | null {
  const body: StepEditBody = {};
  if (next.name !== undefined && next.name !== (stored.name ?? '')) body.name = next.name;
  if (next.inputRef !== undefined && next.inputRef !== (stored.inputRef ?? '')) {
    body.inputRef = next.inputRef;
  }
  if (next.config !== undefined) {
    const storedConfig = stored.config ?? null;
    const changed =
      next.config === '' ? storedConfig !== null : !sameJson(storedConfig, next.config);
    if (changed) body.config = next.config;
  }
  return Object.keys(body).length > 0 ? body : null;
}

/** The body that puts back, for each key `applied` wrote, the value `before` held. */
export function stepRevertBody(
  before: { name?: string | undefined; inputRef?: string | null | undefined; config?: unknown },
  applied: StepEditBody,
): StepEditBody {
  const back: StepEditBody = {};
  if (applied.name !== undefined) back.name = before.name ?? '';
  if (applied.inputRef !== undefined) back.inputRef = before.inputRef ?? '';
  if (applied.config !== undefined) back.config = storedConfig(before) ?? '';
  return back;
}

/** `{ name }` when the name moved, else `null`. */
export function workflowEditBody(
  stored: { name?: string },
  next: { name?: string },
): UpdateWorkflowRequest | null {
  if (next.name === undefined || next.name === (stored.name ?? '')) return null;
  return { name: next.name };
}

export function builderCreateWorkflow(body: CreateWorkflowRequest) {
  return unwrap(createWorkflow(body, authHeaders()));
}

export function builderUpdateWorkflow(id: string, body: UpdateWorkflowRequest) {
  return unwrap(updateWorkflow(id, body, authHeaders()));
}

/** Replaces the workflow's input form; an empty list removes it. */
export function builderSetInputForm(id: string, fields: WorkflowInputField[]) {
  return unwrap(setWorkflowInputForm(id, { fields }, authHeaders()));
}

export function builderDeleteWorkflow(id: string) {
  return unwrap(deleteWorkflow(id, authHeaders()));
}

export function builderAddStep(id: string, body: StepCreateBody) {
  const wire: CreateStepRequest = withWireConfig(body);
  return unwrap(addStep(id, wire, authHeaders()));
}

export function builderUpdateStep(id: string, stepId: string, body: StepEditBody) {
  const wire: UpdateStepRequest = withWireConfig(body);
  return unwrap(updateStep(id, stepId, wire, authHeaders()));
}

export function builderDeleteStep(id: string, stepId: string) {
  return unwrap(deleteWorkflowStep(id, stepId, authHeaders()));
}

export function builderReorderSteps(id: string, stepIds: string[]) {
  return unwrap(reorderWorkflowSteps(id, { stepIds }, authHeaders()));
}

export function builderGetGraph(id: string) {
  return unwrap(getWorkflowGraph(id, authHeaders()));
}

/** Every step type the server runs, with its published params schema. */
export function builderGetStepTypes() {
  return unwrap(getStepTypes(authHeaders()));
}

/** What stops the live draft from running now, and the step types this server cannot run. */
export function builderGetReadiness(id: string) {
  return unwrap(getWorkflowReadiness(id, authHeaders()));
}

/**
 * What one run of the live draft costs, step by step; `null` while credits are off (the server answers 503).
 * Other failures are thrown.
 */
export async function builderGetWorkflowEstimate(id: string): Promise<WorkflowEstimate | null> {
  try {
    return await unwrap(getWorkflowEstimate(id, authHeaders()));
  } catch (error) {
    if (error instanceof ApiError && error.status === 503) return null;
    throw error;
  }
}

/** The published version against the live draft (the server's default sides); 404 means no version exists. */
export async function builderGetDraftDiff(id: string): Promise<WorkflowVersionDiffResponse | null> {
  try {
    return await unwrap(diffWorkflowVersions(id, undefined, authHeaders()));
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) return null;
    throw error;
  }
}
