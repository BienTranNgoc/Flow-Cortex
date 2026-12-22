import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import { createElement, type ReactNode } from 'react';
import { MemoryRouter } from 'react-router-dom';
import { stubApi } from '../../test/fakeApi';
import { LIST_URL, ONE_URL, ROWS_URL, batch, callsTo, pageOf, row } from './batchesFixtures';
import { batchKeys, findChildBatchId, useBatchQuery, useBatchRows, usePauseBatch } from './useBatches';

function makeClient() {
  return new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
}

function wrapperFor(client: QueryClient) {
  return function Wrapper({ children }: Readonly<{ children: ReactNode }>) {
    return createElement(
      QueryClientProvider,
      { client },
      createElement(MemoryRouter, null, children),
    );
  };
}

/** Lets pending promises settle without moving the clock. */
async function flush() {
  await act(async () => {
    for (let i = 0; i < 60; i += 1) await vi.advanceTimersByTimeAsync(0);
  });
}

async function advance(ms: number) {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
  });
  await flush();
}

describe('useBatches', () => {
  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  it('reads a running batch again at 5000 ms and not at 4999 ms', async () => {
    vi.useFakeTimers();
    stubApi({ [`GET ${ONE_URL}`]: { status: 200, body: batch() } });
    renderHook(() => useBatchQuery('b1'), { wrapper: wrapperFor(makeClient()) });
    await flush();
    expect(callsTo(ONE_URL)).toBe(1);

    await advance(4999);
    expect(callsTo(ONE_URL)).toBe(1);

    await advance(1);
    expect(callsTo(ONE_URL)).toBe(2);
  });

  it('stops reading once the batch answers completed', async () => {
    vi.useFakeTimers();
    let reads = 0;
    stubApi({
      [`GET ${ONE_URL}`]: () => {
        reads += 1;
        return { status: 200, body: batch(reads === 1 ? {} : { status: 'completed' }) };
      },
    });
    renderHook(() => useBatchQuery('b1'), { wrapper: wrapperFor(makeClient()) });
    await flush();

    await advance(5000);
    expect(callsTo(ONE_URL)).toBe(2);

    await advance(5000);
    await advance(5000);
    expect(callsTo(ONE_URL)).toBe(2);
  });

  it('keeps reading a paused batch and never reads a finished one again', async () => {
    vi.useFakeTimers();
    stubApi({ [`GET ${ONE_URL}`]: { status: 200, body: batch({ status: 'paused' }) } });
    const paused = renderHook(() => useBatchQuery('b1'), { wrapper: wrapperFor(makeClient()) });
    await flush();
    await advance(5000);
    expect(callsTo(ONE_URL)).toBe(2);
    paused.unmount();
    vi.unstubAllGlobals();

    stubApi({
      [`GET ${ONE_URL}`]: { status: 200, body: batch({ status: 'completed_with_errors' }) },
    });
    renderHook(() => useBatchQuery('b1'), { wrapper: wrapperFor(makeClient()) });
    await flush();
    await advance(15_000);
    expect(callsTo(ONE_URL)).toBe(1);
  });

  it('reads the shown rows page at the same 5000 ms only while polling', async () => {
    vi.useFakeTimers();
    stubApi({ [`GET ${ROWS_URL}`]: pageOf([row(1)], 1, 0, 50) });
    const polling = renderHook(
      () => {
        useBatchRows('b1', undefined, 0, true);
      },
      { wrapper: wrapperFor(makeClient()) },
    );
    await flush();
    await advance(4999);
    expect(callsTo(ROWS_URL)).toBe(1);
    await advance(1);
    expect(callsTo(ROWS_URL)).toBe(2);
    polling.unmount();
    vi.unstubAllGlobals();

    stubApi({ [`GET ${ROWS_URL}`]: pageOf([row(1)], 1, 0, 50) });
    renderHook(
      () => {
        useBatchRows('b1', undefined, 0, false);
      },
      { wrapper: wrapperFor(makeClient()) },
    );
    await flush();
    await advance(15_000);
    expect(callsTo(ROWS_URL)).toBe(1);
  });

  it('writes the answer of a pause into the cache the detail page reads', async () => {
    const client = makeClient();
    stubApi({ 'POST /api/v1/batches/b1/pause': { status: 200, body: batch({ status: 'paused' }) } });
    const { result } = renderHook(() => usePauseBatch('b1'), { wrapper: wrapperFor(client) });

    await act(async () => {
      await result.current.mutateAsync();
    });

    expect(client.getQueryData(batchKeys.one('b1'))).toMatchObject({ id: 'b1', status: 'paused' });
  });

  it('finds the child of a retried batch by parentBatchId in the list of the same workflow', async () => {
    const calls = stubApi({
      [`GET ${LIST_URL}`]: pageOf([batch({ id: 'b2', parentBatchId: 'b1' }), batch({ id: 'b1' })]),
    });

    await expect(findChildBatchId('w1', 'b1')).resolves.toBe('b2');
    expect(calls).toHaveLength(1);
    expect(String(vi.mocked(fetch).mock.calls[0]?.[0])).toContain('workflowId=w1');
  });

  it('answers undefined when no batch of the workflow has the parent', async () => {
    stubApi({ [`GET ${LIST_URL}`]: pageOf([batch({ id: 'b1' })]) });

    await expect(findChildBatchId('w1', 'b1')).resolves.toBeUndefined();
  });

  it('sends no request for an empty id', async () => {
    stubApi({ [`GET ${ONE_URL}`]: { status: 200, body: batch() } });
    const { result } = renderHook(() => useBatchQuery(''), { wrapper: wrapperFor(makeClient()) });

    await waitFor(() => expect(result.current.fetchStatus).toBe('idle'));
    expect(callsTo(ONE_URL)).toBe(0);
  });
});
