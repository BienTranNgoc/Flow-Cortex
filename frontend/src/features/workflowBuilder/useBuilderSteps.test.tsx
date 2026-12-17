import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { problem, stubBuilderApi, writes, WORKFLOW_PATH, type StepSeed } from './builderTestKit';
import { useBuilderSteps } from './useBuilderSteps';
import { useCreateWorkflow, useDeleteWorkflow, useRenameWorkflow } from './useBuilderWorkflow';

const STEPS: StepSeed[] = [
  { id: 'a', name: 'A' },
  { id: 'b', name: 'B' },
  { id: 'c', name: 'C' },
];

function setup() {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  const invalidate = vi.spyOn(queryClient, 'invalidateQueries');
  const wrapper = ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
  );
  return { queryClient, invalidate, wrapper };
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('useBuilderSteps', () => {
  it('sends the body of an add and of an edit', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const { wrapper } = setup();
    const { result } = renderHook(() => useBuilderSteps('w1'), { wrapper });

    await act(() => result.current.add.mutateAsync({ type: 'echo' }));
    await act(() => result.current.edit.mutateAsync({ stepId: 'a', body: { name: 'Greet' } }));

    expect(writes(calls).map(({ method, path, body }) => [method, path, body])).toEqual([
      ['POST', `${WORKFLOW_PATH}/steps`, { type: 'echo' }],
      ['PATCH', `${WORKFLOW_PATH}/steps/a`, { name: 'Greet' }],
    ]);
  });

  it('sends a delete and a reorder with every id once', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const { wrapper } = setup();
    const { result } = renderHook(() => useBuilderSteps('w1'), { wrapper });

    await act(() => result.current.reorder.mutateAsync(['c', 'a', 'b']));
    await act(() => result.current.remove.mutateAsync('b'));

    expect(writes(calls).map(({ method, path, body }) => [method, path, body])).toEqual([
      ['PUT', `${WORKFLOW_PATH}/steps/order`, { stepIds: ['c', 'a', 'b'] }],
      ['DELETE', `${WORKFLOW_PATH}/steps/b`, undefined],
    ]);
  });

  it('runs two writes one after the other', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const { calls } = stubBuilderApi({
      steps: STEPS,
      override: async (call) => {
        if (call.method === 'PATCH' && call.path.endsWith('/steps/a')) await gate;
        return undefined;
      },
    });
    const { wrapper } = setup();
    const { result } = renderHook(() => useBuilderSteps('w1'), { wrapper });

    let first: Promise<unknown> = Promise.resolve();
    let second: Promise<unknown> = Promise.resolve();
    act(() => {
      first = result.current.edit.mutateAsync({ stepId: 'a', body: { name: 'One' } });
      second = result.current.remove.mutateAsync('b');
    });
    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    // The second write has not left while the first is unanswered.
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(writes(calls)).toHaveLength(1);

    release();
    await act(async () => {
      await Promise.all([first, second]);
    });
    expect(writes(calls).map((call) => call.method)).toEqual(['PATCH', 'DELETE']);
  });

  it('releases the queue when a write fails', async () => {
    const { calls } = stubBuilderApi({
      steps: STEPS,
      override: (call) =>
        call.method === 'PATCH' ? problem(409, { detail: 'changed' }) : undefined,
    });
    const { wrapper } = setup();
    const { result } = renderHook(() => useBuilderSteps('w1'), { wrapper });

    let failed: Promise<unknown> = Promise.resolve();
    let next: Promise<unknown> = Promise.resolve();
    act(() => {
      failed = result.current.edit.mutateAsync({ stepId: 'a', body: { name: 'One' } });
      failed.catch(() => undefined);
      next = result.current.add.mutateAsync({ type: 'echo' });
    });
    await act(async () => {
      await expect(failed).rejects.toMatchObject({ status: 409 });
      await next;
    });

    expect(writes(calls).map((call) => call.method)).toEqual(['PATCH', 'POST']);
  });

  it('invalidates the workflow and the list after a write, and only then', async () => {
    stubBuilderApi({
      steps: STEPS,
      override: (call) => (call.method === 'DELETE' ? problem(409) : undefined),
    });
    const { wrapper, invalidate } = setup();
    const { result } = renderHook(() => useBuilderSteps('w1'), { wrapper });

    await act(() => result.current.add.mutateAsync({ type: 'echo' }));
    expect(invalidate.mock.calls.map(([filters]) => filters?.queryKey)).toEqual([
      ['workflows', 'w1'],
      ['workflows'],
    ]);

    invalidate.mockClear();
    await act(async () => {
      await result.current.remove.mutateAsync('a').catch(() => undefined);
    });
    expect(invalidate).not.toHaveBeenCalled();
  });

  it('creates, renames and deletes a workflow with the right bodies and refreshes', async () => {
    const { calls } = stubBuilderApi({
      steps: STEPS,
      override: (call) =>
        call.method === 'DELETE' && call.path === WORKFLOW_PATH ? problem(404) : undefined,
    });
    const { wrapper, invalidate, queryClient } = setup();
    const create = renderHook(() => useCreateWorkflow(), { wrapper });
    const rename = renderHook(() => useRenameWorkflow('w1'), { wrapper });
    const remove = renderHook(() => useDeleteWorkflow('w1'), { wrapper });

    await act(() => create.result.current.mutateAsync('Untitled workflow'));
    await act(() => rename.result.current.mutateAsync({ name: 'Caption clips v2' }));
    // A 404 means the workflow is already gone, which counts as deleted.
    await act(() => remove.result.current.mutateAsync());

    expect(writes(calls).map(({ method, path, body }) => [method, path, body])).toEqual([
      ['POST', '/api/v1/workflows', { name: 'Untitled workflow' }],
      ['PATCH', WORKFLOW_PATH, { name: 'Caption clips v2' }],
      ['DELETE', WORKFLOW_PATH, undefined],
    ]);
    const keys = invalidate.mock.calls.map(([filters]) => JSON.stringify(filters?.queryKey));
    expect(keys).toContain(JSON.stringify(['workflows', 'new1']));
    expect(keys).toContain(JSON.stringify(['workflows', 'w1']));
    expect(queryClient.getQueryData(['workflows', 'w1'])).toBeUndefined();
  });
});
