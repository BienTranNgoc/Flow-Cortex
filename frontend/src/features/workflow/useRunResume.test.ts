import { setToken, type RunResponse } from '@flow-cortex/api-client';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook } from '@testing-library/react';
import { createElement, type ReactNode } from 'react';
import { stubApi } from '../../test/fakeApi';
import { useExecuteStep, useResetStep, useRetryRun, useRetryStep } from './useRunResume';

const RUN: RunResponse = {
  id: 'r1',
  workflowId: 'w1',
  status: 'running',
  input: 'in',
  steps: [],
  insightPending: false,
};

function setup<T>(hook: () => T) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  queryClient.setQueryData(['runs', 'r1'], { ...RUN, status: 'error' });
  queryClient.setQueryData(['credits', 'balance'], { balance: 1, granted: 1 });
  const wrapper = ({ children }: { children: ReactNode }) =>
    createElement(QueryClientProvider, { client: queryClient }, children);
  return { queryClient, ...renderHook(hook, { wrapper }) };
}

describe('useRunResume', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('replaces the cached run with the answer of a retry', async () => {
    stubApi({ 'POST /api/v1/runs/r1/steps/s1/retry': { status: 200, body: RUN } });
    const { result, queryClient } = setup(() => useRetryStep('r1'));

    await act(() => result.current.mutateAsync({ stepId: 's1' }));

    expect(queryClient.getQueryData<RunResponse>(['runs', 'r1'])?.status).toBe('running');
  });

  it('sends no body until the member chose "Run anyway", for retry and for execute', async () => {
    const calls = stubApi({
      'POST /api/v1/runs/r1/steps/s1/retry': { status: 200, body: RUN },
      'POST /api/v1/runs/r1/steps/s1/execute': { status: 200, body: RUN },
    });
    const retry = setup(() => useRetryStep('r1'));
    const execute = setup(() => useExecuteStep('r1'));

    await act(() => retry.result.current.mutateAsync({ stepId: 's1' }));
    await act(() => retry.result.current.mutateAsync({ stepId: 's1', acknowledgeCost: true }));
    await act(() => execute.result.current.mutateAsync({ stepId: 's1', acknowledgeCost: true }));

    expect(calls.map((call) => call.body)).toEqual([
      undefined,
      { acknowledgeCost: true },
      { acknowledgeCost: true },
    ]);
  });

  it('marks the balance stale after a reset and after a retry of the run', async () => {
    stubApi({
      'POST /api/v1/runs/r1/steps/s1/reset': { status: 200, body: RUN },
      'POST /api/v1/runs/r1/retry': { status: 200, body: { ...RUN, id: 'r2' } },
      'GET /api/v1/credits/balance': { status: 200, body: { balance: 9, granted: 9 } },
    });
    const reset = setup(() => useResetStep('r1'));
    const again = setup(() => useRetryRun('r1'));

    await act(() => reset.result.current.mutateAsync({ stepId: 's1' }));
    await act(() => again.result.current.mutateAsync({ fromStepOrder: 3 }));

    expect(reset.queryClient.getQueryState(['credits', 'balance'])?.isInvalidated).toBe(true);
    expect(again.queryClient.getQueryState(['credits', 'balance'])?.isInvalidated).toBe(true);
  });

  it('keeps the run of a run retry under its own key and sends fromStepOrder', async () => {
    const calls = stubApi({
      'POST /api/v1/runs/r1/retry': { status: 200, body: { ...RUN, id: 'r2' } },
    });
    const { result, queryClient } = setup(() => useRetryRun('r1'));

    await act(() => result.current.mutateAsync({ fromStepOrder: 3 }));

    expect(calls[0]?.body).toEqual({ fromStepOrder: 3 });
    expect(queryClient.getQueryData<RunResponse>(['runs', 'r2'])?.id).toBe('r2');
    expect(queryClient.getQueryData<RunResponse>(['runs', 'r1'])?.status).toBe('error');
  });

  it.each([
    ['a run that is gone', 404, 'workflow.run.notFound'],
    ['a workflow that is gone', 404, 'workflow.notFound'],
    ['a state that changed', 409, 'workflow.runStep.notFailed'],
  ])('marks the cached run stale after a refusal for %s', async (_name, status, code) => {
    stubApi({
      'POST /api/v1/runs/r1/steps/s1/retry': { status, body: { status, code, detail: 'x' } },
    });
    const { result, queryClient } = setup(() => useRetryStep('r1'));

    await act(() => result.current.mutateAsync({ stepId: 's1' }).catch(() => undefined));

    expect(queryClient.getQueryState(['runs', 'r1'])?.isInvalidated).toBe(true);
  });

  it('leaves the cached run alone after a refusal that changes nothing about it', async () => {
    stubApi({
      'POST /api/v1/runs/r1/steps/s1/retry': {
        status: 409,
        body: { status: 409, code: 'workflow.runStep.itemsRunning', detail: 'x' },
      },
    });
    const { result, queryClient } = setup(() => useRetryStep('r1'));

    await act(() => result.current.mutateAsync({ stepId: 's1' }).catch(() => undefined));

    expect(queryClient.getQueryState(['runs', 'r1'])?.isInvalidated).toBe(false);
  });
});
