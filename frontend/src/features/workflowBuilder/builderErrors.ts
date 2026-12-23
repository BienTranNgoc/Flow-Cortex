import { ApiError } from '@flow-cortex/api-client';
import i18n from '../../lib/i18n';
import { parseFileSentence, type FileFault } from './fileRefs';
import { faultText, lastKey, paramLabel } from './paramLabels';
import { parseRefusalLine, type RuleFault } from './paramRules';

/** The write that produced a refusal; the server's 409 carries no code, so this tells its kinds apart. */
export type BuilderOperation =
  | 'loadWorkflow'
  | 'createWorkflow'
  | 'renameWorkflow'
  | 'editForm'
  | 'deleteWorkflow'
  | 'addStep'
  | 'editStep'
  | 'renameStep'
  | 'deleteStep'
  | 'reorderSteps';

export interface RefusalText {
  /** Full i18n key under `workflowBuilder.errors`. */
  key: string;
  params: Record<string, unknown>;
  /** The server's own sentence, shown as a second line when it has one. */
  serverLine?: string | undefined;
}

export interface FieldRefusal extends RefusalText {
  /** The request field the entry belongs to, e.g. `name`, `inputRef`, `config`, `type`, `position`. */
  field: string;
  /** One-based order in the list the write would produce, for `steps[i]` entries. */
  order?: number | undefined;
  /** For a `steps[i].config` line of the form `<path>: <CODE> <detail>`: what it says, for the field it names. */
  configFault?: RuleFault | undefined;
  /** For a `steps[i].config` or `steps[i].type` sentence about `outputInputs`. */
  fileFault?: FileFault | undefined;
}

export interface Refusal extends RefusalText {
  fields: FieldRefusal[];
}

export interface RefusalContext {
  /** Highest position the server accepts on an add, for the `position` text. */
  max?: number;
}

const PREFIX = 'workflowBuilder.errors.';
const STEP_ENTRY = /^steps\[(\d+)]\.(\w+)$/;
const OUTPUT_INPUT_INDEX = /^outputInputs\[(\d+)\](?:\.|$)/;

/** Converts a field refusal entry into a `FileFault` when it concerns `outputInputs`. */
export function fileFaultOf(entry: FieldRefusal): FileFault | null {
  if (entry.fileFault) return entry.fileFault;
  const fault = entry.configFault;
  if (!fault) return null;
  const match = OUTPUT_INPUT_INDEX.exec(fault.path);
  if (!match) return null;
  return { code: fault.code, index: Number(match[1]), params: fault.params };
}

const text = (
  name: string,
  serverLine?: string,
  params: Record<string, unknown> = {},
): RefusalText => ({
  key: PREFIX + name,
  params,
  serverLine,
});

const isWorkflowOperation = (operation: BuilderOperation) =>
  operation === 'createWorkflow' || operation === 'renameWorkflow';

const translate = i18n.t;

/**
 * A `steps[i].config` rule line in the UI language: the sentence names the step, the field and the
 * rule. The server's own line is dropped, so no English reaches a Vietnamese screen.
 */
function configEntry(configFault: RuleFault, order: number | undefined): FieldRefusal {
  const label = paramLabel(translate, '', lastKey(configFault.path));
  const known = faultText(translate, label, configFault);
  // The generic sentence already names the field; the others are led by its label.
  const generic = translate('workflowBuilder.paramErrors.generic', { field: label });
  const reason = known === generic ? known : `${label}: ${known}`;
  return { ...text('configAt', undefined, { order, reason }), field: 'config', order, configFault };
}

function fileEntry(field: string, fileFault: FileFault, order: number | undefined): FieldRefusal {
  const reason = translate(`workflowBuilder.errors.fileRef.${fileFault.code}`, fileFault.params);
  return { ...text('configAt', undefined, { order, reason }), field, order, fileFault };
}

function fieldRefusal(
  operation: BuilderOperation,
  rawField: string,
  reason: string,
  code: string | undefined,
  context: RefusalContext,
): FieldRefusal {
  const indexed = STEP_ENTRY.exec(rawField);
  const field = indexed?.[2] ?? rawField;
  const order = indexed?.[1] === undefined ? undefined : Number(indexed[1]) + 1;
  const entry = (name: string, params: Record<string, unknown> = {}): FieldRefusal => ({
    ...text(name, reason, params),
    field,
    order,
  });

  if (code === 'WORKFLOW_STEP_ORDER_INVALID') return entry('orderInvalid', { order });
  if (code === 'WORKFLOW_STEP_REFERENCE_INVALID') return entry('referenceInvalid');
  switch (field) {
    case 'name':
      return entry(isWorkflowOperation(operation) ? 'nameInvalid' : 'stepNameTooLong');
    case 'inputRef':
      return entry('inputRefTooLong');
    case 'type': {
      if (indexed) {
        const fileFault = parseFileSentence(reason);
        if (fileFault) return fileEntry('type', fileFault, order);
      }
      // Outside an add, `steps[i].type` means the step landing at i+1 may not open the workflow.
      return operation === 'addStep' || order === undefined
        ? entry('typeRefused')
        : entry('typeRefusedStart', { order });
    }
    case 'config': {
      if (!indexed) return entry('configNotObject');
      const configFault = parseRefusalLine(reason);
      if (configFault) return configEntry(configFault, order);
      const fileFault = parseFileSentence(reason);
      return fileFault ? fileEntry('config', fileFault, order) : entry('configRefused');
    }
    case 'position':
      return entry('positionInvalid', { max: context.max });
    case 'stepIds':
      return entry('orderStale');
    case 'expiresAt':
      return entry('expiresAt');
    default:
      return entry('generic');
  }
}

function withFields(
  first: FieldRefusal,
  fields: FieldRefusal[],
  detail: string | undefined,
): Refusal {
  return {
    key: first.key,
    params: first.params,
    // A mapped config or file-ref rule says everything in the UI language; the problem's own detail is English.
    serverLine: first.configFault || first.fileFault ? undefined : (first.serverLine ?? detail),
    fields,
  };
}

function conflict(operation: BuilderOperation, detail: string | undefined): RefusalText {
  switch (operation) {
    case 'deleteStep':
      return text('referenced', detail);
    case 'renameStep':
      return text('nameReferenced', detail);
    case 'reorderSteps':
      return text('orderStale', detail);
    default:
      return text('concurrentUpdate', detail);
  }
}

/** Maps a failed authoring call to the words, fields and parameters the UI shows. */
export function mapRefusal(
  operation: BuilderOperation,
  error: unknown,
  context: RefusalContext = {},
): Refusal {
  const plain = (refusal: RefusalText): Refusal => ({ ...refusal, fields: [] });
  if (!(error instanceof ApiError)) return plain(text('network'));

  const { status, problem } = error;
  const detail = problem?.detail?.trim() || undefined;
  const code = problem?.code;
  const errors = Object.entries(problem?.errors ?? {});

  if (status >= 500 || status === 429) return plain(text('network'));
  if (status === 403) return plain(text('ownerOnly', detail));
  if (status === 404) {
    const stepWrite =
      operation === 'editStep' || operation === 'renameStep' || operation === 'deleteStep';
    return plain(text(stepWrite ? 'stepGone' : 'notFound', detail));
  }
  if (status === 409) return plain(conflict(operation, detail));
  if (code === 'CAPABILITY_LOCKED') return plain(text('capabilityLocked', detail));

  if (status === 400 || status === 422) {
    const refused = invalidInputRefusal(operation, status, code, errors, detail, context);
    if (refused) return refused;
  }
  return plain(text('generic', detail));
}

/** The refusal for a 400 or 422, or `undefined` when nothing in it says what was wrong. */
function invalidInputRefusal(
  operation: BuilderOperation,
  status: number,
  code: string | undefined,
  errors: [string, string][],
  detail: string | undefined,
  context: RefusalContext,
): Refusal | undefined {
  const fields = errors.map(([field, reason]) =>
    fieldRefusal(operation, field, reason, code, context),
  );
  const [first] = fields;
  if (first) return withFields(first, fields, detail);
  if (code === 'WORKFLOW_STEP_REFERENCE_INVALID') {
    const refusal = text('referenceInvalid', detail);
    return { ...refusal, fields: [{ ...refusal, field: 'inputRef' }] };
  }
  if (status === 422 && operation === 'addStep' && !code) {
    return { ...text('tooManySteps', detail), fields: [] };
  }
  return undefined;
}
