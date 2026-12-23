import type { WorkflowResponse } from '@flow-cortex/api-client';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { stubApi, type FakeReply } from '../../test/fakeApi';
import { useBookmarkToggle } from './useBookmark';

function workflow(id: string, bookmarked: boolean): WorkflowResponse {
  return {
    id,
    name: id,
    visibility: 'public',
    available: true,
    allowFork: true,
    forkCount: 0,
    generateInsight: false,
    bookmarked,
    owned: false,
    startInput: 'text',
    inputFields: [],
    steps: [],
  };
}

const PUT = 'PUT /api/v1/workflows/w1/bookmark';

function setup() {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  queryClient.setQueryData(['workflows'], [workflow('w1', false), workflow('w2', true)]);
  queryClient.setQueryData(['workflows', 'w1'], workflow('w1', false));
  const wrapper = ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
  );
  const hook = renderHook(() => useBookmarkToggle('w1'), { wrapper });
  const listOf = () => queryClient.getQueryData<WorkflowResponse[]>(['workflows']);
  return { ...hook, queryClient, listOf };
}

describe('useBookmarkToggle', () => {
  it('changes both caches at once and puts them back when the request fails with 500', async () => {
    let answer: (reply: FakeReply) => void = () => {};
    stubApi({ [PUT]: () => new Promise<FakeReply>((resolve) => (answer = resolve)) });
    const { result, queryClient, listOf } = setup();

    act(() => result.current.toggle(false));
    await waitFor(() => expect(listOf()?.[0]?.bookmarked).toBe(true));
    expect(queryClient.getQueryData<WorkflowResponse>(['workflows', 'w1'])?.bookmarked).toBe(true);
    expect(listOf()?.[1]?.bookmarked).toBe(true);

    answer({ status: 500, body: { status: 500 } });
    await waitFor(() => expect(listOf()?.[0]?.bookmarked).toBe(false));
    expect(queryClient.getQueryData<WorkflowResponse>(['workflows', 'w1'])?.bookmarked).toBe(false);
    expect(result.current.error).not.toBeNull();
  });

  it('sends one request for two presses before the first one ends', async () => {
    let answer: (reply: FakeReply) => void = () => {};
    const calls = stubApi({ [PUT]: () => new Promise<FakeReply>((resolve) => (answer = resolve)) });
    const { result } = setup();

    act(() => {
      result.current.toggle(false);
      result.current.toggle(false);
    });
    await waitFor(() => expect(calls.filter((call) => call.method === 'PUT')).toHaveLength(1));

    answer({ status: 200, body: { bookmarked: true } });
    await waitFor(() => expect(result.current.isPending).toBe(false));
    expect(calls.filter((call) => call.method === 'PUT')).toHaveLength(1);
  });

  it('does not cancel an in-flight versions read of the same workflow', async () => {
    stubApi({ [PUT]: { status: 200, body: { bookmarked: true } } });
    const { result, queryClient } = setup();
    let release: () => void = () => {};
    const versionsRead = queryClient.fetchQuery({
      queryKey: ['workflows', 'w1', 'versions'],
      queryFn: () => new Promise<string[]>((resolve) => (release = () => resolve(['v1']))),
    });

    act(() => result.current.toggle(false));
    await waitFor(() => expect(result.current.isPending).toBe(false));
    release();

    await expect(versionsRead).resolves.toEqual(['v1']);
    expect(queryClient.getQueryState(['workflows', 'w1', 'versions'])?.status).toBe('success');
  });

  it('drops the workflow from the list cache when the server answers 404', async () => {
    stubApi({ [PUT]: { status: 404, body: { status: 404, detail: 'Workflow not found' } } });
    const { result, queryClient, listOf } = setup();

    act(() => result.current.toggle(false));

    await waitFor(() => expect(listOf()?.map((item) => item.id)).toEqual(['w2']));
    expect(queryClient.getQueryData(['workflows', 'w1'])).toBeUndefined();
  });
});
