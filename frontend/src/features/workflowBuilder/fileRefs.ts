import type { StepFileSlot, StepFiles } from '@flow-cortex/api-client';

/**
 * The file references of one step (`config.outputInputs`) as the editor models them: one row per
 * plain slot and per row of a numbered slot, each holding the earlier step output it reads. Pure
 * logic; the section component draws it. The slots, kinds and outputs come from the server's
 * published `files` object, so nothing here names a step type.
 */

/** A step as the editor needs it: its place in the workflow, its name and its type. */
export interface EarlierStep {
  readonly order: number;
  readonly name?: string | null | undefined;
  readonly type?: string | undefined;
}

/** What one editing session knows: the edited type's files, its place, and every step. */
export interface FileEnv {
  readonly files: StepFiles;
  /** The edited step's order; in the add dialog, the position the new step will take. */
  readonly order: number;
  /** Every step of the workflow, in order; only those before `order` can be read. */
  readonly steps: readonly EarlierStep[];
  readonly filesOf: (type: string | undefined) => StepFiles | undefined;
}

/** The output of an earlier step a row reads. */
export interface Pick {
  readonly stepOrder: number;
  readonly outputName: string;
}

export interface Candidate {
  readonly pick: Pick;
  readonly kind: string;
  readonly step: EarlierStep;
}

/** Rows per slot key; a plain slot has one entry, a numbered slot one per row. `null` is an empty row. */
export type Rows = Readonly<Record<string, readonly (Pick | null)[]>>;

export interface FileModel {
  readonly rows: Rows;
  /** Stored items the slots do not describe; kept as they are. */
  readonly extras: readonly unknown[];
}

export interface RefItem {
  readonly stepOrder: number;
  readonly outputName: string;
  readonly inputKey: string;
  readonly optional: boolean;
}

export interface Origin {
  readonly slot: string;
  readonly index: number;
}

const isRecord = (value: unknown): value is Record<string, unknown> =>
  typeof value === 'object' && value !== null && !Array.isArray(value);

export const slotsOf = (files: StepFiles | undefined): readonly StepFileSlot[] =>
  files?.inputs ?? [];

/** The input key row `index` (0-based) of a slot writes. */
export const inputKeyOf = (slot: StepFileSlot, index: number): string =>
  slot.numbered ? `${slot.key}_${index + 1}` : slot.key;

const sameKind = (slot: StepFileSlot, kind: string) => slot.kinds.includes(kind);

/**
 * The outputs a slot may read: earlier steps only, kinds the slot takes, source types that declare
 * their outputs, and for a type that only reads remote sources, only source types.
 */
export function candidatesFor(env: FileEnv, slot: StepFileSlot): Candidate[] {
  const out: Candidate[] = [];
  const earlier = env.steps.filter((step) => step.order < env.order);
  for (const step of [...earlier].sort((a, b) => a.order - b.order)) {
    const source = env.filesOf(step.type);
    if (!source?.outputs) continue;
    if (env.files.remoteSourcesOnly && !source.source) continue;
    for (const output of source.outputs) {
      if (!sameKind(slot, output.kind)) continue;
      out.push({
        pick: { stepOrder: step.order, outputName: output.name },
        kind: output.kind,
        step,
      });
    }
  }
  return out;
}

/** The only fitting output of a required plain slot, else `null`. */
function preselect(env: FileEnv, slot: StepFileSlot): Pick | null {
  if (slot.numbered || !slot.required) return null;
  const fitting = candidatesFor(env, slot);
  return fitting.length === 1 ? (fitting[0] as Candidate).pick : null;
}

const startRows = (slot: StepFileSlot): number => (slot.numbered ? Math.max(slot.min, 1) : 1);

/** The rows of a new step: the minimum per slot, a lone fitting source preselected. */
export function initialModel(env: FileEnv): FileModel {
  const rows: Record<string, (Pick | null)[]> = {};
  for (const slot of slotsOf(env.files)) {
    rows[slot.key] = Array.from({ length: startRows(slot) }, (_, index) =>
      index === 0 ? preselect(env, slot) : null,
    );
  }
  return { rows, extras: [] };
}

const itemPick = (value: unknown): (Pick & { inputKey: string }) | null => {
  if (!isRecord(value)) return null;
  const { stepOrder, outputName, inputKey } = value;
  if (typeof stepOrder !== 'number' || !Number.isInteger(stepOrder)) return null;
  if (typeof outputName !== 'string' || outputName === '') return null;
  if (typeof inputKey !== 'string' || inputKey === '') return null;
  return { stepOrder, outputName, inputKey };
};

/** Rows from the stored `outputInputs`; items no slot describes, or that are malformed, are kept as extras. */
export function modelFromStored(files: StepFiles, stored: unknown): FileModel {
  const slots = slotsOf(files);
  const items = Array.isArray(stored) ? (stored as unknown[]) : [];
  const plain = new Map<string, Pick>();
  const numbered = new Map<string, Map<number, Pick>>();
  const extras: unknown[] = [];
  for (const raw of items) {
    const parsed = itemPick(raw);
    const pick = parsed && { stepOrder: parsed.stepOrder, outputName: parsed.outputName };
    const slot = parsed && slots.find((candidate) => matches(candidate, parsed.inputKey));
    if (!parsed || !pick || !slot) {
      extras.push(raw);
      continue;
    }
    if (slot.numbered) {
      const n = Number(parsed.inputKey.slice(slot.key.length + 1));
      const own = numbered.get(slot.key) ?? new Map<number, Pick>();
      if (own.has(n)) extras.push(raw);
      else own.set(n, pick);
      numbered.set(slot.key, own);
    } else if (plain.has(slot.key)) extras.push(raw);
    else plain.set(slot.key, pick);
  }
  const rows: Record<string, (Pick | null)[]> = {};
  for (const slot of slots) {
    if (!slot.numbered) {
      rows[slot.key] = [plain.get(slot.key) ?? null];
      continue;
    }
    const picks = [...(numbered.get(slot.key) ?? new Map<number, Pick>())]
      .sort(([a], [b]) => a - b)
      .map(([, pick]) => pick);
    const padded: (Pick | null)[] = [...picks];
    while (padded.length < startRows(slot)) padded.push(null);
    rows[slot.key] = padded;
  }
  return { rows, extras };
}

/** Whether `inputKey` is the key of this slot (`key`, or `key_<n>` with n from 1 for a numbered one). */
function matches(slot: StepFileSlot, inputKey: string): boolean {
  if (!slot.numbered) return inputKey === slot.key;
  return new RegExp(`^${slot.key}_[1-9]\\d*$`).test(inputKey);
}

/** Every item the model writes, each with the row it comes from (`null` for a kept extra). */
export function entriesOf(
  files: StepFiles,
  model: FileModel,
): { item: unknown; origin: Origin | null }[] {
  const out: { item: unknown; origin: Origin | null }[] = [];
  for (const slot of slotsOf(files)) {
    let written = 0;
    (model.rows[slot.key] ?? []).forEach((pick, index) => {
      if (!pick) return;
      const item: RefItem = {
        stepOrder: pick.stepOrder,
        outputName: pick.outputName,
        inputKey: inputKeyOf(slot, slot.numbered ? written : 0),
        optional: !slot.required,
      };
      written += 1;
      out.push({ item, origin: { slot: slot.key, index } });
    });
  }
  for (const extra of model.extras) out.push({ item: extra, origin: null });
  return out;
}

/** The `outputInputs` list the model writes; `undefined` when nothing is filled, so the key is absent. */
export function listOf(files: StepFiles, model: FileModel): unknown[] | undefined {
  const list = entriesOf(files, model).map((entry) => entry.item);
  return list.length === 0 ? undefined : list;
}

const rowsOfSlot = (model: FileModel, key: string) => model.rows[key] ?? [];

export function withPick(
  model: FileModel,
  key: string,
  index: number,
  pick: Pick | null,
): FileModel {
  const own = [...rowsOfSlot(model, key)];
  own[index] = pick;
  return { ...model, rows: { ...model.rows, [key]: own } };
}

export function withAdded(model: FileModel, key: string): FileModel {
  return { ...model, rows: { ...model.rows, [key]: [...rowsOfSlot(model, key), null] } };
}

/** Drops row `index`; the later rows move up, so the keys stay contiguous from 1. */
export function withoutRow(model: FileModel, key: string, index: number): FileModel {
  const own = rowsOfSlot(model, key).filter((_, at) => at !== index);
  return { ...model, rows: { ...model.rows, [key]: own } };
}

export const canAdd = (slot: StepFileSlot, count: number): boolean =>
  slot.numbered && count < slot.max;

export const canRemove = (slot: StepFileSlot, count: number): boolean =>
  slot.numbered && count > slot.min;

/** The empty rows of required slots: a step with these cannot be added or saved. */
export function emptyRequired(files: StepFiles, model: FileModel): Origin[] {
  const out: Origin[] = [];
  for (const slot of slotsOf(files)) {
    if (!slot.required) continue;
    rowsOfSlot(model, slot.key).forEach((pick, index) => {
      if (!pick) out.push({ slot: slot.key, index });
    });
  }
  return out;
}

/** Required slots with no source to choose from and none stored: the step cannot be added yet. */
export function unreachableSlots(env: FileEnv, model: FileModel): string[] {
  return slotsOf(env.files)
    .filter(
      (slot) =>
        slot.required &&
        !rowsOfSlot(model, slot.key).some((pick) => pick !== null) &&
        candidatesFor(env, slot).length === 0,
    )
    .map((slot) => slot.key);
}

export type PickState = 'ok' | 'stale' | 'missing' | 'later';

/** Whether a stored reference still fits: a step that exists, is earlier, and publishes the output. */
export function pickState(env: FileEnv, pick: Pick): PickState {
  const step = env.steps.find((entry) => entry.order === pick.stepOrder);
  if (!step) return 'missing';
  if (step.order >= env.order) return 'later';
  const outputs = env.filesOf(step.type)?.outputs;
  if (outputs && !outputs.some((output) => output.name === pick.outputName)) return 'stale';
  return 'ok';
}

/** A refusal of the file references, in a form that names a row without the server's English. */
export interface FileFault {
  /** A sentence code below, `GENERIC`, or a rule code from a `outputInputs[i].<field>: CODE` line. */
  readonly code: string;
  /** The item of the sent list the line names. */
  readonly index?: number | undefined;
  readonly stepOrder?: number | undefined;
  readonly outputName?: string | undefined;
  readonly inputKey?: string | undefined;
  readonly params: Readonly<Record<string, string | number>>;
}

const FORWARD = /^outputInputs reads step (\d+), which does not run before step (\d+)$/;
const DUPLICATE = /^outputInputs gives input key '(.+)' twice$/;
const UNDECLARED =
  /^outputInputs reads '(.+)' from step (\d+), which records (?:no files|only: .*)$/;
const NEEDS_FILE =
  /^'.+' (?:needs a file from an earlier step|follows an ingest step), so it must read /;
const INLINE = /^only a remote step reads outputInputs; /;

/**
 * The fault a server sentence about `outputInputs` states, or `null` for any other text. Any other
 * sentence that starts with `outputInputs` is `GENERIC`, so it still gets a translated line.
 */
export function parseFileSentence(line: string): FileFault | null {
  const text = line.trim();
  const forward = FORWARD.exec(text);
  if (forward) {
    const stepOrder = Number(forward[1]);
    return {
      code: 'FORWARD_READ',
      stepOrder,
      params: { step: stepOrder, own: Number(forward[2]) },
    };
  }
  const duplicate = DUPLICATE.exec(text);
  if (duplicate) {
    const inputKey = duplicate[1] as string;
    return { code: 'DUPLICATE_KEY', inputKey, params: { key: inputKey } };
  }
  const undeclared = UNDECLARED.exec(text);
  if (undeclared) {
    const outputName = undeclared[1] as string;
    const stepOrder = Number(undeclared[2]);
    return {
      code: 'UNDECLARED_FILE',
      stepOrder,
      outputName,
      params: { step: stepOrder, file: outputName },
    };
  }
  if (NEEDS_FILE.test(text)) return { code: 'NEEDS_EARLIER_FILE', params: {} };
  if (INLINE.test(text)) return { code: 'INLINE_READS', params: {} };
  return text.startsWith('outputInputs') ? { code: 'GENERIC', params: {} } : null;
}

/** The row a fault belongs to, or `null` when it belongs to the section as a whole. */
export function placeFault(files: StepFiles, model: FileModel, fault: FileFault): Origin | null {
  const entries = entriesOf(files, model);
  if (fault.index !== undefined) return entries[fault.index]?.origin ?? null;
  const found = (test: (item: Record<string, unknown>) => boolean, last = false) => {
    const hits = entries.filter(
      (entry) => entry.origin !== null && isRecord(entry.item) && test(entry.item),
    );
    return (last ? hits.at(-1) : hits[0])?.origin ?? null;
  };
  switch (fault.code) {
    case 'FORWARD_READ':
      return found((item) => item['stepOrder'] === fault.stepOrder);
    case 'UNDECLARED_FILE':
      return found(
        (item) => item['stepOrder'] === fault.stepOrder && item['outputName'] === fault.outputName,
      );
    case 'DUPLICATE_KEY':
      return found((item) => item['inputKey'] === fault.inputKey, true);
    default:
      return null;
  }
}
