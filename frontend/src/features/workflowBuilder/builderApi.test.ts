import { describe, expect, it, vi } from 'vitest';
import { addStep, getStepTypes, updateStep } from '@flow-cortex/api-client';
import type * as ApiClient from '@flow-cortex/api-client';
import {
  builderAddStep,
  builderGetStepTypes,
  builderUpdateStep,
  stepEditBody,
  workflowEditBody,
} from './builderApi';

vi.mock('@flow-cortex/api-client', async (importOriginal) => ({
  ...(await importOriginal<typeof ApiClient>()),
  updateStep: vi.fn(async () => ({ status: 200, data: {} })),
  addStep: vi.fn(async () => ({ status: 201, data: {} })),
  getStepTypes: vi.fn(async () => ({ status: 200, data: [{ type: 'echo' }] })),
}));

const stored = { name: 'Fetch', inputRef: '{step:1}', config: { quality: 'best' } };

describe('step and workflow edit bodies', () => {
  it('sends only the keys that changed and nothing when nothing did', () => {
    expect(
      stepEditBody(stored, { name: 'Fetch 2', inputRef: '{step:1}', config: { quality: 'best' } }),
    ).toEqual({
      name: 'Fetch 2',
    });
    expect(
      stepEditBody(stored, { name: 'Fetch', inputRef: '{step:1}', config: { quality: 'best' } }),
    ).toBeNull();
    expect(workflowEditBody({ name: 'A' }, { name: 'B' })).toEqual({ name: 'B' });
    expect(workflowEditBody({ name: 'A' }, { name: 'A' })).toBeNull();
  });

  it('never puts a type in an edit body', async () => {
    const withType = { name: 'X', type: 'echo' } as Parameters<typeof stepEditBody>[1];
    expect(stepEditBody(stored, withType)).not.toHaveProperty('type');

    await builderUpdateStep('w1', 's1', { name: 'X' });
    expect(vi.mocked(updateStep).mock.calls.at(-1)?.[2]).not.toHaveProperty('type');
  });

  it('hands the server the config as an object, not a string', async () => {
    const body = stepEditBody(stored, { config: { quality: 'worst' } });
    expect(body?.config).toEqual({ quality: 'worst' });

    await builderUpdateStep('w1', 's1', body ?? {});
    const sent = vi.mocked(updateStep).mock.calls.at(-1)?.[2];
    expect(typeof sent?.config).toBe('object');
    expect(sent?.config).toEqual({ quality: 'worst' });
  });

  it('sends an empty string for a field that was emptied', () => {
    expect(stepEditBody(stored, { name: '', inputRef: '', config: '' })).toEqual({
      name: '',
      inputRef: '',
      config: '',
    });
    expect(stepEditBody({ name: 'A' }, { inputRef: '', config: '' })).toBeNull();
  });

  it('reads the step types through the generated client and returns the list', async () => {
    await expect(builderGetStepTypes()).resolves.toEqual([{ type: 'echo' }]);
    expect(vi.mocked(getStepTypes)).toHaveBeenCalledTimes(1);
  });

  it('adds with only the type when no config is given, and with the config as an object when it is', async () => {
    await builderAddStep('w1', { type: 'echo' });
    expect(vi.mocked(addStep).mock.calls.at(-1)?.[1]).toEqual({ type: 'echo' });

    await builderAddStep('w1', { type: 'connector.call', config: { connector: 'crm' } });
    const sent = vi.mocked(addStep).mock.calls.at(-1)?.[1];
    expect(typeof sent?.config).toBe('object');
    expect(sent).toEqual({ type: 'connector.call', config: { connector: 'crm' } });
  });
});
