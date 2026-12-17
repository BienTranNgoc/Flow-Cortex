import { describe, expect, it } from 'vitest';
import type { ParamField } from '@flow-cortex/api-client';
import snapshot from '../../../../contracts/step-param-schemas.json';
import {
  checkConfig,
  checkField,
  parseNumberInput,
  parseRefusalLine,
  type RuleFault,
} from './paramRules';

const field = (partial: Partial<ParamField> & Pick<ParamField, 'key' | 'kind'>): ParamField => ({
  required: false,
  choices: null,
  min: null,
  max: null,
  maxLength: null,
  maxItems: null,
  default: null,
  closed: null,
  fields: [],
  ...partial,
});

type SnapshotType = { closed: boolean; fields: ParamField[] };
const types = snapshot.types as unknown as Record<string, SnapshotType>;
const llm = types['llm.text'] as SnapshotType;
const fieldOf = (type: string, key: string): ParamField => {
  const found = types[type]?.fields.find((entry) => entry.key === key);
  if (!found) throw new Error(`${type}.${key} is not in the snapshot`);
  return found;
};

const code = (fault: RuleFault | null) => fault && `${fault.path}: ${fault.code}`;

describe('checkField', () => {
  const tokens = fieldOf('llm.text', 'maxOutputTokens');

  it('judges an integer range at its boundaries: 0 and 8193 fail, 1 and 8192 pass', () => {
    expect(checkField(tokens, 0)).toMatchObject({
      code: 'OUT_OF_RANGE',
      params: { min: 1, max: 8192 },
    });
    expect(checkField(tokens, 1)).toBeNull();
    expect(checkField(tokens, 8192)).toBeNull();
    expect(checkField(tokens, 8193)).toMatchObject({ code: 'OUT_OF_RANGE' });
  });

  it('reports a one-sided range as at least or at most', () => {
    const atLeast = field({ key: 'n', kind: 'integer', min: 1 });
    const atMost = field({ key: 'n', kind: 'integer', max: 5 });
    expect(checkField(atLeast, 0)?.params).toEqual({ min: 1 });
    expect(checkField(atMost, 6)?.params).toEqual({ max: 5 });
    expect(checkField(atLeast, 10_000)).toBeNull();
  });

  it('counts text in code points: 32000 emoji pass, 32001 fail', () => {
    const prompt = fieldOf('llm.text', 'prompt');
    expect(checkField(prompt, '😀'.repeat(32000))).toBeNull();
    expect(checkField(prompt, '😀'.repeat(32001))).toMatchObject({
      code: 'TOO_LONG',
      params: { max: 32000 },
    });
  });

  it('judges a number range on decimals: 2 passes, 2.01 and -0.1 fail', () => {
    const temperature = fieldOf('llm.text', 'temperature');
    expect(checkField(temperature, 2)).toBeNull();
    expect(checkField(temperature, 0)).toBeNull();
    expect(checkField(temperature, 2.01)).toMatchObject({ code: 'OUT_OF_RANGE' });
    expect(checkField(temperature, -0.1)).toMatchObject({ code: 'OUT_OF_RANGE' });
  });

  it('reads a whole number written 30.0 as an integer, and a fraction as the wrong type', () => {
    const whole = field({ key: 'n', kind: 'integer' });
    expect(checkField(whole, 30.0)).toBeNull();
    expect(checkField(whole, 30.5)).toMatchObject({
      code: 'WRONG_TYPE',
      params: { type: 'integer' },
    });
  });

  it('gives WRONG_TYPE for each kind with the type the server names', () => {
    const wrong = (kind: string, value: unknown) =>
      checkField(field({ key: 'k', kind, choices: ['a'] }), value)?.params;
    expect(wrong('text', 5)).toEqual({ type: 'text' });
    expect(wrong('integer', '2000')).toEqual({ type: 'integer' });
    expect(wrong('number', '1')).toEqual({ type: 'number' });
    expect(wrong('boolean', 'true')).toEqual({ type: 'boolean' });
    expect(wrong('choice', 1)).toEqual({ type: 'text' });
    expect(wrong('list', {})).toEqual({ type: 'list' });
    expect(wrong('map', [])).toEqual({ type: 'map' });
    expect(wrong('object', 'x')).toEqual({ type: 'object' });
    expect(checkField(field({ key: 'k', kind: 'json' }), 5)).toBeNull();
  });

  it('puts WRONG_TYPE before every range check and NOT_IN_LIST before nothing else', () => {
    expect(checkField(tokens, '2000')?.code).toBe('WRONG_TYPE');
    const format = fieldOf('llm.text', 'outputFormat');
    expect(checkField(format, 'markdown')).toMatchObject({
      code: 'NOT_IN_LIST',
      params: { list: 'text, json' },
    });
    expect(checkField(format, 'json')).toBeNull();
  });

  it('checks a list: WRONG_TYPE, then TOO_MANY before its items', () => {
    const headers = fieldOf('connector.call', 'headers');
    expect(headers.kind).toBe('map');
    const list = field({ key: 'xs', kind: 'list', maxItems: 2 });
    expect(checkField(list, 'x')?.code).toBe('WRONG_TYPE');
    expect(checkField(list, [1, 2, 3])).toMatchObject({ code: 'TOO_MANY', params: { max: 2 } });
    expect(checkField(list, [1, 2])).toBeNull();
    const map = field({ key: 'h', kind: 'map', maxItems: 1 });
    expect(checkField(map, { a: 1, b: 2 })?.code).toBe('TOO_MANY');
    expect(checkField(map, { a: 1 })).toBeNull();
  });

  it('checks the items of a list that declares item fields, with item paths', () => {
    const outputInputs = fieldOf('align_audio', 'outputInputs');
    expect(code(checkField(outputInputs, [{ stepOrder: 1, outputName: 'a' }]))).toBe(
      'outputInputs[0].inputKey: REQUIRED',
    );
    expect(
      code(checkField(outputInputs, [{ stepOrder: 1, outputName: 'a', inputKey: 'video' }, 3])),
    ).toBe('outputInputs[1]: WRONG_TYPE');
    expect(code(checkField(outputInputs, [{ stepOrder: 0, outputName: 'a', inputKey: 'v' }]))).toBe(
      'outputInputs[0].stepOrder: OUT_OF_RANGE',
    );
  });

  it('recurses into an object field with a dotted path and its own closed flag', () => {
    const child = fieldOf('iterate', 'child');
    expect(code(checkField(child, {}))).toBe('child.type: REQUIRED');
    expect(code(checkField(child, { type: 'shout' }))).toBe('child.type: NOT_IN_LIST');
    expect(checkField(child, { type: 'echo', config: { anything: 1 } })).toBeNull();
    // `child` declares `closed: true`, so a key it does not declare is refused.
    expect(child.closed).toBe(true);
    expect(code(checkField(child, { type: 'echo', extra: 1 }))).toBe('child.extra: UNKNOWN_KEY');
  });

  it('treats null and a missing key as absent, REQUIRED only when the field is required', () => {
    const required = field({ key: 'url', kind: 'text', required: true });
    expect(checkField(required, undefined)).toMatchObject({ code: 'REQUIRED' });
    expect(checkField(required, null)).toMatchObject({ code: 'REQUIRED' });
    expect(checkField(required, '')).toBeNull();
    expect(checkField(field({ key: 'url', kind: 'text' }), null)).toBeNull();
    expect(checkField(tokens, null)).toBeNull();
  });

  it('takes null as a value for json, and an empty string as absent only for optional choice, integer, number', () => {
    expect(checkField(field({ key: 'j', kind: 'json', required: true }), null)).toBeNull();
    expect(checkField(field({ key: 'j', kind: 'json', required: true }), undefined)?.code).toBe(
      'REQUIRED',
    );
    expect(checkField(field({ key: 'c', kind: 'choice', choices: ['a'] }), '')).toBeNull();
    expect(checkField(field({ key: 'n', kind: 'integer' }), '')).toBeNull();
    expect(checkField(field({ key: 'n', kind: 'number' }), '')).toBeNull();
    // A required one is not absent when empty: the empty string is judged by its kind.
    expect(
      checkField(field({ key: 'c', kind: 'choice', choices: ['a'], required: true }), '')?.code,
    ).toBe('NOT_IN_LIST');
    expect(checkField(field({ key: 'n', kind: 'integer', required: true }), '')?.code).toBe(
      'WRONG_TYPE',
    );
    expect(checkField(field({ key: 't', kind: 'text', maxLength: 2 }), '')).toBeNull();
  });
});

describe('checkConfig', () => {
  it('reports every invalid field at once, in schema order', () => {
    const faults = checkConfig(llm.fields, { temperature: 3, maxOutputTokens: 0 }, llm.closed);
    expect(faults.map(code)).toEqual([
      'temperature: OUT_OF_RANGE',
      'maxOutputTokens: OUT_OF_RANGE',
    ]);
  });

  it('puts UNKNOWN_KEY first and only for a closed schema, never for model or tier', () => {
    const config = { voice_speed: 1.3, model: 'm', tier: 'cheap', temperature: 5 };
    expect(checkConfig(llm.fields, config, true).map(code)).toEqual([
      'voice_speed: UNKNOWN_KEY',
      'temperature: OUT_OF_RANGE',
    ]);
    expect(checkConfig(llm.fields, config, false).map(code)).toEqual(['temperature: OUT_OF_RANGE']);
  });

  it('cuts a long unknown key to 40 characters and an ellipsis, as the server echoes it', () => {
    const [fault] = checkConfig([], { ['k'.repeat(50)]: 1 }, true);
    expect(fault?.path).toBe(`${'k'.repeat(40)}...`);
  });

  it('declares required fields missing from an empty config', () => {
    const faults = checkConfig(types['connector.call']?.fields ?? [], {}, true);
    expect(faults.map(code)).toEqual(['connector: REQUIRED', 'url: REQUIRED']);
  });

  it('is clean for an empty config on a schema with no required field', () => {
    expect(checkConfig(llm.fields, {}, llm.closed)).toEqual([]);
  });
});

describe('parseNumberInput', () => {
  it('accepts a decimal comma or a point and surrounding blanks', () => {
    expect(parseNumberInput('0,7')).toBe(0.7);
    expect(parseNumberInput('0.7')).toBe(0.7);
    expect(parseNumberInput(' 12 ')).toBe(12);
    expect(parseNumberInput('-1,5')).toBe(-1.5);
    expect(parseNumberInput('1,5e3')).toBe(1500);
  });

  it('refuses text that is not one number', () => {
    for (const text of ['abc', '1,2,3', '1.2.3', '', '0x10', 'NaN', '1 2']) {
      expect(parseNumberInput(text), text).toBeNull();
    }
  });
});

describe('parseRefusalLine', () => {
  it('splits path, code and params of each server line shape', () => {
    expect(parseRefusalLine('temperature: OUT_OF_RANGE 0..2')).toEqual({
      path: 'temperature',
      code: 'OUT_OF_RANGE',
      params: { min: '0', max: '2' },
    });
    expect(parseRefusalLine('maxItems: OUT_OF_RANGE (at least 1)')).toMatchObject({
      params: { min: '1' },
    });
    expect(parseRefusalLine('n: OUT_OF_RANGE at most 5')?.params).toEqual({ max: '5' });
    expect(parseRefusalLine('profile: REQUIRED')).toEqual({
      path: 'profile',
      code: 'REQUIRED',
      params: {},
    });
    expect(parseRefusalLine('outputInputs[0].inputKey: REQUIRED')?.path).toBe(
      'outputInputs[0].inputKey',
    );
    expect(parseRefusalLine('customRegions[0]: WRONG_TYPE (object)')?.params).toEqual({
      type: 'object',
    });
    expect(parseRefusalLine('outputFormat: NOT_IN_LIST (text, json)')?.params).toEqual({
      list: 'text, json',
    });
    expect(parseRefusalLine('prompt: TOO_LONG (max 32000)')?.params).toEqual({ max: '32000' });
    expect(parseRefusalLine('headers: TOO_MANY (max 10)')?.params).toEqual({ max: '10' });
    expect(parseRefusalLine('voice_speed: UNKNOWN_KEY')?.code).toBe('UNKNOWN_KEY');
  });

  it('returns an unknown code as it is, for the caller to map to a generic sentence', () => {
    expect(parseRefusalLine('prompt: NEW_RULE x')).toMatchObject({
      path: 'prompt',
      code: 'NEW_RULE',
    });
  });

  it('returns null for a sentence that has no path and code', () => {
    expect(
      parseRefusalLine("'inspect' needs a file from an earlier step, so it must read it"),
    ).toBeNull();
    expect(parseRefusalLine('bad')).toBeNull();
    expect(parseRefusalLine('')).toBeNull();
  });
});
