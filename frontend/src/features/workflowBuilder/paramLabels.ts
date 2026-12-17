import type { TFunction } from 'i18next';
import { RULE_CODES, type RuleFault } from './paramRules';

type Translate = TFunction;

const PARAMS = 'workflowBuilder.params.';
const ERRORS = 'workflowBuilder.paramErrors.';

/** `maxOutputTokens` and `max_output_tokens` both become "Max output tokens". */
export function humanizeKey(key: string): string {
  const words = key
    .replace(/([a-z0-9])([A-Z])/g, '$1 $2')
    .replace(/[_\s]+/g, ' ')
    .trim()
    .toLowerCase();
  return words.charAt(0).toUpperCase() + words.slice(1);
}

/** The label of a field: the per-type key, then the per-key key, then the humanized key. */
export function paramLabel(t: Translate, type: string, key: string): string {
  const keys = [`${PARAMS}${key}`];
  if (type) keys.unshift(`${PARAMS}byType.${type}.${key}`);
  return t(keys, { defaultValue: humanizeKey(key) });
}

/** The last key of a path such as `outputInputs[0].inputKey`: `inputKey`. */
export function lastKey(path: string): string {
  const tail = path.slice(path.lastIndexOf('.') + 1);
  return tail.replace(/\[\d+]$/, '');
}

/**
 * The sentence for a rule fault in the UI language. A code the client does not know, or a known one
 * whose detail did not parse, gets the generic sentence that names the field.
 */
export function faultText(
  t: Translate,
  fieldLabel: string,
  fault: Omit<RuleFault, 'path'>,
): string {
  const generic = () => t(`${ERRORS}generic`, { field: fieldLabel });
  const { code, params } = fault;
  if (code === 'NOT_JSON') return t(`${ERRORS}NOT_JSON`);
  if (!(RULE_CODES as readonly string[]).includes(code)) return generic();
  switch (code) {
    case 'OUT_OF_RANGE': {
      const { min, max } = params;
      if (min !== undefined && max !== undefined) return t(`${ERRORS}OUT_OF_RANGE`, { min, max });
      if (min !== undefined) return t(`${ERRORS}OUT_OF_RANGE_MIN`, { min });
      return max === undefined ? generic() : t(`${ERRORS}OUT_OF_RANGE_MAX`, { max });
    }
    case 'WRONG_TYPE': {
      const type = String(params['type'] ?? '');
      return type
        ? t(`${ERRORS}WRONG_TYPE`, { type: t(`${ERRORS}types.${type}`, { defaultValue: type }) })
        : generic();
    }
    case 'NOT_IN_LIST':
      return params['list'] === undefined
        ? generic()
        : t(`${ERRORS}NOT_IN_LIST`, { list: params['list'] });
    case 'TOO_LONG':
    case 'TOO_MANY':
      return params['max'] === undefined
        ? generic()
        : t(`${ERRORS}${code}`, { max: params['max'] });
    default:
      return t(`${ERRORS}${code}`);
  }
}
