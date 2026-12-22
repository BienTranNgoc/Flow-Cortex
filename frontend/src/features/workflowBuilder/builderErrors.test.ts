import { describe, expect, it } from 'vitest';
import { ApiError } from '@flow-cortex/api-client';
import type { ProblemDetail } from '@flow-cortex/api-client';
import i18n from '../../lib/i18n';
import { mapRefusal } from './builderErrors';

const refusal = (status: number, problem: Record<string, unknown> = {}) =>
  new ApiError(status, { status, ...problem } as unknown as ProblemDetail);

const key = (name: string) => `workflowBuilder.errors.${name}`;

describe('mapRefusal', () => {
  it('maps 403 to ownerOnly', () => {
    const result = mapRefusal(
      'editStep',
      refusal(403, { code: 'workflow.notOwner', detail: 'Not yours' }),
    );
    expect(result.key).toBe(key('ownerOnly'));
    expect(result.serverLine).toBe('Not yours');
  });

  it('maps 404 on load to notFound', () => {
    expect(mapRefusal('loadWorkflow', refusal(404)).key).toBe(key('notFound'));
  });

  it('maps 404 on a step write to stepGone', () => {
    expect(mapRefusal('editStep', refusal(404)).key).toBe(key('stepGone'));
    expect(mapRefusal('deleteStep', refusal(404)).key).toBe(key('stepGone'));
  });

  it('tells a workflow name 400 from a step name 400', () => {
    const errors = { name: 'size must be between 0 and 255' };
    const workflow = mapRefusal('createWorkflow', refusal(400, { errors }));
    expect(workflow.key).toBe(key('nameInvalid'));
    expect(workflow.fields).toMatchObject([{ field: 'name', serverLine: errors.name }]);
    expect(mapRefusal('editStep', refusal(400, { errors })).key).toBe(key('stepNameTooLong'));
    expect(mapRefusal('editStep', refusal(400, { errors: { inputRef: 'too long' } })).key).toBe(
      key('inputRefTooLong'),
    );
  });

  it('maps steps[i] type and config entries to order i+1', () => {
    const result = mapRefusal(
      'addStep',
      refusal(400, {
        errors: { 'steps[2].type': "unknown capability 'x'", 'steps[0].config': 'bad' },
      }),
    );
    expect(result.fields).toMatchObject([
      { field: 'type', key: key('typeRefused'), order: 3, serverLine: "unknown capability 'x'" },
      { field: 'config', key: key('configRefused'), order: 1 },
    ]);
  });

  it('maps a 422 on config to configNotObject', () => {
    const result = mapRefusal('editStep', refusal(422, { errors: { config: 'not an object' } }));
    expect(result.key).toBe(key('configNotObject'));
    expect(result.fields[0]?.field).toBe('config');
  });

  it('maps a 400 on position and carries the highest position', () => {
    const result = mapRefusal('addStep', refusal(400, { errors: { position: 'out of range' } }), {
      max: 4,
    });
    expect(result.key).toBe(key('positionInvalid'));
    expect(result.params).toEqual({ max: 4 });
  });

  it('maps an add that exceeds the step limit to tooManySteps', () => {
    const result = mapRefusal('addStep', refusal(422, { detail: 'Too many steps' }));
    expect(result.key).toBe(key('tooManySteps'));
    expect(result.serverLine).toBe('Too many steps');
  });

  it('maps WORKFLOW_STEP_REFERENCE_INVALID to referenceInvalid on the reference field', () => {
    const result = mapRefusal(
      'editStep',
      refusal(422, {
        code: 'WORKFLOW_STEP_REFERENCE_INVALID',
        errors: { inputRef: 'No such step' },
      }),
    );
    expect(result.key).toBe(key('referenceInvalid'));
    expect(result.fields).toMatchObject([{ field: 'inputRef', serverLine: 'No such step' }]);
  });

  it('names every steps[i].inputRef entry of WORKFLOW_STEP_ORDER_INVALID with order i+1', () => {
    const result = mapRefusal(
      'reorderSteps',
      refusal(422, {
        code: 'WORKFLOW_STEP_ORDER_INVALID',
        errors: { 'steps[0].inputRef': 'reads later', 'steps[2].inputRef': 'reads later' },
      }),
    );
    expect(result.key).toBe(key('orderInvalid'));
    expect(result.fields.map((field) => field.params)).toEqual([{ order: 1 }, { order: 3 }]);
  });

  it('maps a 409 on a step delete to referenced', () => {
    expect(mapRefusal('deleteStep', refusal(409, { detail: 'Read by step 3' }))).toMatchObject({
      key: key('referenced'),
      serverLine: 'Read by step 3',
    });
  });

  it('maps a 409 on a step rename to nameReferenced', () => {
    expect(mapRefusal('renameStep', refusal(409)).key).toBe(key('nameReferenced'));
  });

  it('maps a 409 on reorder to orderStale and any other 409 to concurrentUpdate', () => {
    expect(mapRefusal('reorderSteps', refusal(409)).key).toBe(key('orderStale'));
    expect(mapRefusal('editStep', refusal(409)).key).toBe(key('concurrentUpdate'));
    expect(mapRefusal('renameWorkflow', refusal(409)).key).toBe(key('concurrentUpdate'));
  });

  it('falls back to generic for the unmapped and to network for outages', () => {
    expect(mapRefusal('editStep', refusal(418, { detail: 'teapot' }))).toMatchObject({
      key: key('generic'),
      serverLine: 'teapot',
    });
    expect(mapRefusal('editStep', new TypeError('Failed to fetch')).key).toBe(key('network'));
    expect(mapRefusal('editStep', refusal(503)).key).toBe(key('network'));
    expect(mapRefusal('editStep', refusal(429)).key).toBe(key('network'));
  });
});

describe('mapRefusal: step config lines', () => {
  const config = (operation: 'editStep' | 'addStep', line: string, index = 0) =>
    mapRefusal(operation, refusal(400, { errors: { [`steps[${index}].config`]: line } }));
  const sentence = (refused: ReturnType<typeof mapRefusal>) =>
    i18n.t(refused.key, refused.params) as string;

  it('maps a rule line to the field, the code and its numbers, in the UI language', () => {
    const result = config('editStep', 'temperature: OUT_OF_RANGE 0..2');

    expect(result.fields).toMatchObject([
      {
        field: 'config',
        order: 1,
        key: key('configAt'),
        configFault: {
          path: 'temperature',
          code: 'OUT_OF_RANGE',
          params: { min: '0', max: '2' },
        },
      },
    ]);
    expect(result.serverLine).toBeUndefined();
    expect(sentence(result)).toBe('Step 1: Temperature: Must be between 0 and 2');
    expect(sentence(result)).not.toMatch(/OUT_OF_RANGE/);
  });

  it('shows a code it does not know as the generic sentence naming the field', () => {
    const result = config('editStep', 'prompt: NEW_RULE x');

    expect(result.fields[0]).toMatchObject({ configFault: { path: 'prompt', code: 'NEW_RULE' } });
    expect(sentence(result)).toBe('Step 1: The value of Prompt is not accepted');
    expect(sentence(result)).not.toMatch(/NEW_RULE/);
  });

  it('names the step and the field when an add is refused because of another step', () => {
    const result = config('addStep', 'profile: REQUIRED', 2);

    expect(result.fields[0]).toMatchObject({ order: 3, configFault: { path: 'profile' } });
    expect(sentence(result)).toBe('Step 3: Profile: This field is required');
  });

  it('names the leaf field of a nested path', () => {
    const result = config('editStep', 'outputInputs[0].inputKey: REQUIRED');

    expect(sentence(result)).toBe('Step 1: Input key: This field is required');
  });

  it('keeps the generic text for a sentence with no known shape, and its own line as the second line', () => {
    const line = 'the step cannot start a workflow here';
    const result = config('editStep', line);

    expect(result.key).toBe(key('configRefused'));
    expect(result.fields[0]).toMatchObject({ key: key('configRefused'), serverLine: line });
    expect(result.fields[0]).not.toHaveProperty('configFault');
    expect(result.fields[0]).not.toHaveProperty('fileFault');
  });

  describe('file-reference declaration sentences', () => {
    const CASES: [string, string, Record<string, unknown>, string, string][] = [
      [
        'a forward read',
        'outputInputs reads step 3, which does not run before step 2',
        { code: 'FORWARD_READ', stepOrder: 3 },
        'Step 3 comes after this step, so it cannot be read. Choose an earlier step.',
        'Bước 3 đứng sau bước này nên không đọc được. Hãy chọn một bước đứng trước.',
      ],
      [
        'a duplicate key',
        "outputInputs gives input key 'video' twice",
        { code: 'DUPLICATE_KEY', inputKey: 'video' },
        'Two rows fill the same slot (video). Each slot takes one file.',
        'Hai dòng cùng điền một ô (video). Mỗi ô chỉ nhận một tệp.',
      ],
      [
        'an undeclared file',
        "outputInputs reads 'source_video' from step 1, which records only: audio, video",
        { code: 'UNDECLARED_FILE', stepOrder: 1, outputName: 'source_video' },
        'The file source_video is no longer produced by step 1. Choose another file.',
        'Bước 1 không còn tạo tệp source_video. Hãy chọn tệp khác.',
      ],
      [
        'an undeclared file of a step that records none',
        "outputInputs reads 'x' from step 2, which records no files",
        { code: 'UNDECLARED_FILE', stepOrder: 2, outputName: 'x' },
        'The file x is no longer produced by step 2. Choose another file.',
        'Bước 2 không còn tạo tệp x. Hãy chọn tệp khác.',
      ],
      [
        'a file needed from an earlier step',
        "'inspect' needs a file from an earlier step, so it must read it through outputInputs",
        { code: 'NEEDS_EARLIER_FILE' },
        'Choose the files this step reads from earlier steps.',
        'Hãy chọn các tệp mà bước này đọc từ những bước trước.',
      ],
      [
        'a step after an ingest step',
        "'flip' follows an ingest step, so it must read the file through outputInputs",
        { code: 'NEEDS_EARLIER_FILE' },
        'Choose the files this step reads from earlier steps.',
        'Hãy chọn các tệp mà bước này đọc từ những bước trước.',
      ],
      [
        'an inline step that reads files',
        "only a remote step reads outputInputs; 'echo' runs inline",
        { code: 'INLINE_READS' },
        'This step type does not read files from other steps. Remove its file references.',
        'Loại bước này không đọc tệp từ bước khác. Hãy xóa các tham chiếu tệp của nó.',
      ],
      [
        'any other outputInputs sentence',
        'outputInputs must be a non-empty list of {stepOrder, outputName, inputKey} entries',
        { code: 'GENERIC' },
        'The file references of this step were not accepted. Choose the files again.',
        'Các tham chiếu tệp của bước này không được chấp nhận. Hãy chọn lại tệp.',
      ],
    ];

    it.each(CASES)(
      'maps %s to a fault with no English server text, in EN',
      (_, line, fault, en) => {
        const result = config('editStep', line, 1);

        expect(result.fields[0]).toMatchObject({
          field: 'config',
          order: 2,
          key: key('configAt'),
          fileFault: fault,
        });
        expect(result.serverLine).toBeUndefined();
        expect(sentence(result)).toBe(`Step 2: ${en}`);
        expect(sentence(result)).not.toMatch(/records|outputInputs|ingest step/);
      },
    );

    it.each(CASES)('maps %s to the same fault in VI', async (_, line, fault, _en, vi) => {
      await i18n.changeLanguage('vi');
      try {
        const result = config('editStep', line, 1);

        expect(result.fields[0]).toMatchObject({ fileFault: fault });
        expect(sentence(result)).toBe(`Bước 2: ${vi}`);
      } finally {
        await i18n.changeLanguage('en');
      }
    });

    it('maps the needs-a-file sentence that arrives on the type field to the same fault', () => {
      const result = mapRefusal(
        'addStep',
        refusal(400, {
          errors: {
            'steps[0].type':
              "'inspect' needs a file from an earlier step, so it must read it through outputInputs",
          },
        }),
      );

      expect(result.fields[0]).toMatchObject({
        field: 'type',
        order: 1,
        fileFault: { code: 'NEEDS_EARLIER_FILE' },
      });
      expect(result.serverLine).toBeUndefined();
      expect(sentence(result)).toBe('Step 1: Choose the files this step reads from earlier steps.');
    });

    it('keeps an indexed code line as a rule fault the section places by index', () => {
      const result = config('editStep', 'outputInputs[1].outputName: REQUIRED', 2);

      expect(result.fields[0]).toMatchObject({
        configFault: { path: 'outputInputs[1].outputName', code: 'REQUIRED' },
      });
      expect(sentence(result)).toBe('Step 3: Output name: This field is required');
    });
  });

  it('leaves CAPABILITY_LOCKED as it was', () => {
    const result = mapRefusal(
      'editStep',
      refusal(422, { code: 'CAPABILITY_LOCKED', errors: { config: 'child.type is locked' } }),
    );
    expect(result.key).toBe(key('capabilityLocked'));
    expect(result.fields).toEqual([]);
  });
});
