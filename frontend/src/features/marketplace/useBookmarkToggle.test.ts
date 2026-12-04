import { setToken } from '@flow-cortex/api-client';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import { createElement, type ReactNode } from 'react';
import { stubApi } from '../../test/fakeApi';
import { useBookmarkToggle } from './useMarketplace';

const item = (id: string, bookmarked: boolean) => ({ workflow: { id }, bookmarked });
const flagsOf = (data: unknown) =>
  (data as { data: { workflow: { id: string }; bookmarked: boolean }[] }).data.map(
    (entry) => `${entry.workflow.id}:${entry.bookmarked}`,
  );

function renderToggle() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  queryClient.setQueryData(['marketplace', 'browse', 'k'], {
    pages: [{ data: [item('w1', false), item('w2', false)] }],
    pageParams: [0],
  });
  queryClient.setQueryData(['marketplace', 'recommended'], { data: [item('w1', false)] });
  queryClient.setQueryData(['marketplace', 'similar', 'w2'], { data: [item('w1', false)] });
  const wrapper = ({ children }: { children: ReactNode }) =>
    createElement(QueryClientProvider, { client: queryClient }, children);
  return { queryClient, ...renderHook(() => useBookmarkToggle(), { wrapper }) };
}

afterEach(() => {
  setToken(null);
  vi.unstubAllGlobals();
});

describe('useBookmarkToggle', () => {
  it('bookmarkSendsTrueAndFlagsEveryCachedCopy', async () => {
    setToken('member', true);
    const calls = stubApi({
      'PUT /api/v1/workflows/w1/bookmark': { status: 200, body: { bookmarked: true } },
    });
    const { result, queryClient } = renderToggle();

    await act(() => result.current.mutateAsync({ id: 'w1', bookmarked: true }));

    expect(calls.find((call) => call.method === 'PUT')?.body).toEqual({ bookmarked: true });
    const browse = queryClient.getQueryData<{ pages: unknown[] }>(['marketplace', 'browse', 'k']);
    expect(flagsOf(browse?.pages[0])).toEqual(['w1:true', 'w2:false']);
    expect(flagsOf(queryClient.getQueryData(['marketplace', 'recommended']))).toEqual(['w1:true']);
    expect(flagsOf(queryClient.getQueryData(['marketplace', 'similar', 'w2']))).toEqual([
      'w1:true',
    ]);
  });

  it('unbookmarkSendsFalseAndClearsTheFlag', async () => {
    setToken('member', true);
    const calls = stubApi({
      'PUT /api/v1/workflows/w1/bookmark': { status: 200, body: { bookmarked: false } },
    });
    const { result, queryClient } = renderToggle();
    queryClient.setQueryData(['marketplace', 'recommended'], { data: [item('w1', true)] });

    await act(() => result.current.mutateAsync({ id: 'w1', bookmarked: false }));

    expect(calls.find((call) => call.method === 'PUT')?.body).toEqual({ bookmarked: false });
    expect(flagsOf(queryClient.getQueryData(['marketplace', 'recommended']))).toEqual(['w1:false']);
  });

  it('failedRequestLeavesTheCacheUntouched', async () => {
    setToken('member', true);
    stubApi({
      'PUT /api/v1/workflows/w1/bookmark': { status: 404, body: { status: 404, detail: 'gone' } },
    });
    const { result, queryClient } = renderToggle();

    await act(async () => {
      await result.current.mutateAsync({ id: 'w1', bookmarked: true }).catch(() => undefined);
    });

    await waitFor(() => expect(result.current.isError).toBe(true));
    expect(flagsOf(queryClient.getQueryData(['marketplace', 'recommended']))).toEqual(['w1:false']);
  });
});
