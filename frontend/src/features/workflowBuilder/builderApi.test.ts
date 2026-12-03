import { describe, expect, it, vi } from 'vitest';
import { updateStep } from '@flow-cortex/api-client';
import type * as ApiClient from '@flow-cortex/api-client';
import { builderUpdateStep, stepEditBody, workflowEditBody } from './builderApi';

vi.mock('@flow-cortex/api-client', async (importOriginal) => ({
  ...(await importOriginal<typeof ApiClient>()),
  updateStep: vi.fn(async () => ({ status: 200, data: {} })),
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
});
