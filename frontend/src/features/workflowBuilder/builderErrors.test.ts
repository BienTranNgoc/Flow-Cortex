import { describe, expect, it } from 'vitest';
import { ApiError } from '@flow-cortex/api-client';
import type { ProblemDetail } from '@flow-cortex/api-client';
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
