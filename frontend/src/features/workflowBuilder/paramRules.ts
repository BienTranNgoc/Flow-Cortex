import type { ParamField } from '@flow-cortex/api-client';

/**
 * The client side of the server's `ParamContract`: the same rules, in the same order, with the same
 * leniency, judged against the published params schema. See docs/features/workflow-step-params,
 * section "Kiểm tra tham số khi lưu bước".
 */

/** The rule codes the client checks; a refusal may carry others, which are shown as a generic sentence. */
export const RULE_CODES = [
  'UNKNOWN_KEY',
  'REQUIRED',
  'WRONG_TYPE',
  'NOT_IN_LIST',
  'OUT_OF_RANGE',
  'TOO_LONG',
  'TOO_MANY',
] as const;

export type RuleCode = (typeof RULE_CODES)[number];

export interface RuleFault {
  /** Dotted for a nested field, `key[i]` for a list item, e.g. `child.type`, `outputInputs[0].inputKey`. */
  path: string;
  /** A `RuleCode` from the client checks; any code from a server line. */
  code: string;
  /**
   * `WRONG_TYPE`: `type`. `NOT_IN_LIST`: `list`. `OUT_OF_RANGE`: `min` and/or `max`. `TOO_LONG` and
   * `TOO_MANY`: `max`.
   */
  params: Record<string, string | number>;
}

/** Top-level pin keys, never an unknown key (P3 edits them). */
const PIN_KEYS: ReadonlySet<string> = new Set(['model', 'tier']);
const MAX_KEY_ECHO = 40;

const isRecord = (value: unknown): value is Record<string, unknown> =>
  typeof value === 'object' && value !== null && !Array.isArray(value);

/** What the reader sees no value in: a missing key, a null (any kind but json), an empty optional choice or number. */
function readsAsAbsent(field: ParamField, value: unknown): boolean {
  if (value === undefined) return true;
  if (value === null) return field.kind !== 'json';
  const emptyReadsAsDefault =
    field.kind === 'choice' || field.kind === 'integer' || field.kind === 'number';
  return emptyReadsAsDefault && !field.required && value === '';
}

const fault = (path: string, code: RuleCode, params: RuleFault['params'] = {}): RuleFault => ({
  path,
  code,
  params,
});

function rangeFault(path: string, field: ParamField, value: number): RuleFault | null {
  const below = field.min !== null && value < field.min;
  const above = field.max !== null && value > field.max;
  if (!below && !above) return null;
  return fault(path, 'OUT_OF_RANGE', {
    ...(field.min === null ? {} : { min: field.min }),
    ...(field.max === null ? {} : { max: field.max }),
  });
}

function countFault(
  path: string,
  field: ParamField,
  size: number,
  rightShape: boolean,
  type: 'list' | 'map',
): RuleFault | null {
  if (!rightShape) return fault(path, 'WRONG_TYPE', { type });
  if (field.maxItems !== null && size > field.maxItems) {
    return fault(path, 'TOO_MANY', { max: field.maxItems });
  }
  return null;
}

/** The first fault of one present value, descending into the faults of nested fields. */
function checkPresent(path: string, field: ParamField, value: unknown, out: RuleFault[]): void {
  const push = (found: RuleFault | null) => {
    if (found) out.push(found);
  };
  switch (field.kind) {
    case 'text': {
      if (typeof value !== 'string') return push(fault(path, 'WRONG_TYPE', { type: 'text' }));
      if (field.maxLength !== null && [...value].length > field.maxLength) {
        push(fault(path, 'TOO_LONG', { max: field.maxLength }));
      }
      return;
    }
    case 'integer':
      if (typeof value === 'number' && Number.isInteger(value)) {
        return push(rangeFault(path, field, value));
      }
      return push(fault(path, 'WRONG_TYPE', { type: 'integer' }));
    case 'number':
      if (typeof value === 'number') return push(rangeFault(path, field, value));
      return push(fault(path, 'WRONG_TYPE', { type: 'number' }));
    case 'boolean':
      if (typeof value !== 'boolean') push(fault(path, 'WRONG_TYPE', { type: 'boolean' }));
      return;
    case 'choice': {
      if (typeof value !== 'string') return push(fault(path, 'WRONG_TYPE', { type: 'text' }));
      const choices = field.choices ?? [];
      if (!choices.includes(value)) push(fault(path, 'NOT_IN_LIST', { list: choices.join(', ') }));
      return;
    }
    case 'list': {
      const before = out.length;
      const items = Array.isArray(value) ? value : [];
      push(countFault(path, field, items.length, Array.isArray(value), 'list'));
      if (out.length === before && field.fields.length > 0) {
        items.forEach((item, index) => {
          const itemPath = `${path}[${index}]`;
          if (isRecord(item))
            checkObject(`${itemPath}.`, item, field.closed === true, field.fields, false, out);
          else out.push(fault(itemPath, 'WRONG_TYPE', { type: 'object' }));
        });
      }
      return;
    }
    case 'map':
      return push(
        countFault(
          path,
          field,
          isRecord(value) ? Object.keys(value).length : 0,
          isRecord(value),
          'map',
        ),
      );
    case 'object':
      if (isRecord(value))
        checkObject(`${path}.`, value, field.closed === true, field.fields, false, out);
      else push(fault(path, 'WRONG_TYPE', { type: 'object' }));
      return;
    default:
      // json takes any value, null included
      return;
  }
}

/** Per object: the keys it does not declare first, then each declared field in order. */
function checkObject(
  prefix: string,
  object: Record<string, unknown> | undefined,
  closed: boolean,
  fields: readonly ParamField[],
  topLevel: boolean,
  out: RuleFault[],
): void {
  if (closed && object) {
    const declared = new Set(fields.map((field) => field.key));
    for (const name of Object.keys(object)) {
      if (declared.has(name) || (topLevel && PIN_KEYS.has(name))) continue;
      const echo = name.length <= MAX_KEY_ECHO ? name : `${name.slice(0, MAX_KEY_ECHO)}...`;
      out.push(fault(prefix + echo, 'UNKNOWN_KEY'));
    }
  }
  for (const field of fields) {
    const value = object?.[field.key];
    const path = prefix + field.key;
    if (readsAsAbsent(field, value)) {
      if (field.required) out.push(fault(path, 'REQUIRED'));
    } else {
      checkPresent(path, field, value, out);
    }
  }
}

/** The first rule one field (and what nests under it) breaks, or `null`; `path` defaults to the key. */
export function checkField(
  field: ParamField,
  value: unknown,
  path: string = field.key,
): RuleFault | null {
  const out: RuleFault[] = [];
  if (readsAsAbsent(field, value)) {
    if (field.required) out.push(fault(path, 'REQUIRED'));
  } else {
    checkPresent(path, field, value, out);
  }
  return out[0] ?? null;
}

/**
 * Every fault of a config against a schema's top-level fields, in the server's order: for an object
 * the unknown keys (closed only), then each field's first fault. A nested object or list item adds
 * one fault per nested field, so two broken fields show at once.
 */
export function checkConfig(
  fields: readonly ParamField[],
  config: unknown,
  closed: boolean,
): RuleFault[] {
  const out: RuleFault[] = [];
  if (config !== undefined && config !== null && !isRecord(config)) {
    return [fault('config', 'WRONG_TYPE', { type: 'object' })];
  }
  checkObject('', isRecord(config) ? config : undefined, closed, fields, true, out);
  return out;
}

const NUMBER_TEXT = /^[+-]?(\d+([.,]\d*)?|[.,]\d+)(e[+-]?\d+)?$/i;

/** A number typed with a decimal comma or point ("0,7" is 0.7); `null` when the text is not one number. */
export function parseNumberInput(text: string): number | null {
  const trimmed = text.trim();
  if (!NUMBER_TEXT.test(trimmed)) return null;
  const value = Number(trimmed.replace(',', '.'));
  return Number.isFinite(value) ? value : null;
}

// `<path>: <CODE>` then an optional detail, bare or in parentheses.
const REFUSAL_LINE = /^(.{1,300}?): ([A-Z][A-Z_]*)(?: (.*))?$/;

function detailParams(code: string, detail: string): RuleFault['params'] {
  switch (code) {
    case 'WRONG_TYPE':
      return detail ? { type: detail } : {};
    case 'NOT_IN_LIST':
      return detail ? { list: detail } : {};
    case 'TOO_LONG':
    case 'TOO_MANY': {
      const max = /^max (.+)$/.exec(detail)?.[1];
      return max === undefined ? {} : { max };
    }
    case 'OUT_OF_RANGE': {
      const both = /^(.+)\.\.(.+)$/.exec(detail);
      if (both) return { min: both[1] as string, max: both[2] as string };
      const least = /^at least (.+)$/.exec(detail)?.[1];
      if (least !== undefined) return { min: least };
      const most = /^at most (.+)$/.exec(detail)?.[1];
      return most === undefined ? {} : { max: most };
    }
    default:
      return {};
  }
}

/**
 * The parts of a server line `<path>: <CODE> <detail>`, or `null` for a sentence with no such shape
 * (a step type's own rule). An unknown code is returned as it is.
 */
export function parseRefusalLine(line: string): RuleFault | null {
  const match = REFUSAL_LINE.exec(line.trim());
  if (!match) return null;
  const detail = (match[3] ?? '').trim().replace(/^\((.*)\)$/, '$1');
  const code = match[2] as string;
  return { path: match[1] as string, code, params: detailParams(code, detail) };
}
