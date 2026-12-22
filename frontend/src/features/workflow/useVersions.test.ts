import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import { createElement, type ReactNode } from 'react';
import { stubApi } from '../../test/fakeApi';
import { requestedUrls, version, VERSIONS } from './versions/versionsFixtures';
import {
  useHotfix,
  usePinVersion,
  useRenameVersion,
  useRollbackVersion,
  useSaveVersion,
  useSetPublishedVersion,
  useUnpinVersion,
  useVersionsQuery,
} from './useVersions';

function setup() {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  const invalidate = vi.spyOn(queryClient, 'invalidateQueries');
  const wrapper = ({ children }: { children: ReactNode }) =>
    createElement(QueryClientProvider, { client: queryClient }, children);
  return { wrapper, invalidate };
}

const page = (from: number, to: number, next: number | null) => ({
  status: 200,
  body: {
    items: Array.from({ length: from - to + 1 }, (_, i) => version(from - i)),
    nextBeforeVersion: next,
  },
});

describe('useVersionsQuery', () => {
  it('asks for the newest 50 first, without a cursor', async () => {
    stubApi({ [`GET ${VERSIONS}`]: page(120, 71, 71) });
    const { wrapper } = setup();

    const { result } = renderHook(() => useVersionsQuery('w1'), { wrapper });

    await waitFor(() => expect(result.current.isSuccess).toBe(true));
    expect(requestedUrls()).toEqual([`${VERSIONS}?limit=50`]);
    expect(result.current.data?.pages[0]?.items).toHaveLength(50);
  });

  it('appends the next page with beforeVersion set to the server cursor', async () => {
    const replies = [page(120, 71, 71), page(70, 21, 21)];
    stubApi({ [`GET ${VERSIONS}`]: () => replies.shift() ?? { status: 500 } });
    const { wrapper } = setup();
    // The spread reads every field, so the hook re-renders when any of them changes.
    const { result } = renderHook(() => ({ ...useVersionsQuery('w1') }), { wrapper });
    await waitFor(() => expect(result.current.hasNextPage).toBe(true));

    await act(async () => {
      await result.current.fetchNextPage();
    });

    await waitFor(() => expect(result.current.data?.pages).toHaveLength(2));
    expect(requestedUrls()[1]).toBe(`${VERSIONS}?limit=50&beforeVersion=71`);
    const numbers = result.current.data?.pages.flatMap((p) => p.items.map((v) => v.version));
    expect(numbers?.[49]).toBe(71);
    expect(numbers?.[50]).toBe(70);
    expect(numbers).toHaveLength(100);
  });

  it('has no next page when the cursor is null', async () => {
    stubApi({ [`GET ${VERSIONS}`]: page(3, 1, null) });
    const { wrapper } = setup();

    const { result } = renderHook(() => useVersionsQuery('w1'), { wrapper });

    await waitFor(() => expect(result.current.isSuccess).toBe(true));
    expect(result.current.hasNextPage).toBe(false);
  });
});

describe('version writes', () => {
  const saved = { version: version(4), deduplicated: false };

  it('resolves a save with the deduplicated flag off and marks the workflow and its versions stale', async () => {
    stubApi({ [`POST ${VERSIONS}`]: { status: 201, body: saved } });
    const { wrapper, invalidate } = setup();
    const { result } = renderHook(() => useSaveVersion('w1'), { wrapper });

    let answer: Awaited<ReturnType<typeof result.current.mutateAsync>> | undefined;
    await act(async () => {
      answer = await result.current.mutateAsync('Before holiday edit');
    });

    expect(answer?.deduplicated).toBe(false);
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['workflows', 'w1'], exact: true });
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['workflows', 'w1', 'versions'] });
  });

  it('resolves a save of an unchanged draft with deduplicated true', async () => {
    stubApi({ [`POST ${VERSIONS}`]: { status: 200, body: { ...saved, deduplicated: true } } });
    const { wrapper } = setup();
    const { result } = renderHook(() => useSaveVersion('w1'), { wrapper });

    let answer: Awaited<ReturnType<typeof result.current.mutateAsync>> | undefined;
    await act(async () => {
      answer = await result.current.mutateAsync('');
    });

    expect(answer?.deduplicated).toBe(true);
  });

  it.each([
    [
      'rename',
      `PATCH ${VERSIONS}/2`,
      200,
      () => useRenameVersion('w1'),
      { version: 2, changelog: 'x' },
    ],
    ['rollback', `POST ${VERSIONS}/2/rollback`, 200, () => useRollbackVersion('w1'), 2],
    ['hotfix', 'POST /api/v1/workflows/w1/hotfix', 200, () => useHotfix('w1'), 'note'],
    [
      'set published',
      'PATCH /api/v1/workflows/w1/published-version',
      200,
      () => useSetPublishedVersion('w1'),
      'v-2',
    ],
    [
      'pin',
      'POST /api/v1/workflows/w1/pin',
      200,
      () => usePinVersion('w1'),
      { version: 1, reason: 'r' },
    ],
    ['unpin', 'DELETE /api/v1/workflows/w1/pin', 204, () => useUnpinVersion('w1'), undefined],
  ] as const)(
    '%s marks the workflow and its versions stale',
    async (_name, route, status, hook, input) => {
      stubApi({ [route]: { status, body: status === 204 ? undefined : saved } });
      const { wrapper, invalidate } = setup();
      const { result } = renderHook(
        () => hook() as { mutateAsync: (v: unknown) => Promise<unknown> },
        {
          wrapper,
        },
      );

      await act(async () => {
        await result.current.mutateAsync(input);
      });

      expect(invalidate).toHaveBeenCalledWith({ queryKey: ['workflows', 'w1'], exact: true });
      expect(invalidate).toHaveBeenCalledWith({ queryKey: ['workflows', 'w1', 'versions'] });
    },
  );
});
