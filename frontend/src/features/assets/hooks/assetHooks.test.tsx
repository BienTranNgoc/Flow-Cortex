import { act, renderHook, waitFor } from '@testing-library/react';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { QueryClientProvider } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import {
  assetItem,
  callsTo,
  failure,
  groupsBody,
  hookWrapper,
  listBody,
  newClient,
  ok,
  stubAssetApi,
} from '../assetFixtures';
import { groupParams, listParams, MAX_SELECTION } from '../assetsApi';
import { EMPTY_SELECTION, selectAll, toggleSelection } from '../selection';
import { parseFilters, SEARCH_DEBOUNCE_MS, useAssetFilters } from './useAssetFilters';
import { useAssetGroups } from './useAssetGroups';
import { useAssetList } from './useAssetList';
import { useBulkAssets, useTrashAsset, useUpdateAsset } from './useAssetMutations';
import { useAssetViewUrl } from './useAssetQueries';

const LIST = '/api/v1/assets';

afterEach(() => {
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

describe('useAssetFilters', () => {
  function renderFilters(url: string) {
    function Wrapper({ children }: Readonly<{ children: ReactNode }>) {
      return <MemoryRouter initialEntries={[url]}>{children}</MemoryRouter>;
    }
    return renderHook(
      () => {
        const filters = useAssetFilters();
        return { ...filters, search: useLocation().search };
      },
      { wrapper: Wrapper },
    );
  }

  it('reads every filter from the URL and ignores values it does not know', () => {
    const filters = parseFilters(
      new URLSearchParams(
        'kind=video&source=upload&tag=promo&favorite=true&time=7d&q=%20cat%20&sort=size_desc&view=grouped&groupBy=day&group=upload',
      ),
    );
    expect(filters).toEqual({
      kind: 'video',
      source: 'upload',
      tag: 'promo',
      favorite: true,
      time: '7d',
      q: 'cat',
      sort: 'size_desc',
      view: 'grouped',
      groupBy: 'day',
      group: 'upload',
    });
    expect(parseFilters(new URLSearchParams('kind=pdf&sort=random&time=1y')).kind).toBe('all');
    expect(parseFilters(new URLSearchParams('q=' + 'x'.repeat(300))).q).toHaveLength(200);
  });

  it('writes a choice to the URL and drops a value that is the default', () => {
    const { result } = renderFilters('/assets');

    act(() => result.current.update({ kind: 'video', favorite: true }));
    expect(new URLSearchParams(result.current.search).get('kind')).toBe('video');
    expect(result.current.filters.favorite).toBe(true);

    act(() => result.current.update({ kind: 'all' }));
    expect(result.current.search).toBe('?favorite=true');
  });

  it('writes the search trimmed after a pause, capped at 200 characters', () => {
    vi.useFakeTimers();
    const { result } = renderFilters('/assets');

    act(() => result.current.setSearchInput('  cat  '));
    expect(result.current.search).toBe('');
    act(() => {
      vi.advanceTimersByTime(SEARCH_DEBOUNCE_MS);
    });
    expect(new URLSearchParams(result.current.search).get('q')).toBe('cat');

    act(() => result.current.setSearchInput('y'.repeat(260)));
    expect(result.current.searchInput).toHaveLength(200);
    act(() => {
      vi.advanceTimersByTime(SEARCH_DEBOUNCE_MS);
    });
    expect(new URLSearchParams(result.current.search).get('q')).toHaveLength(200);
  });

  it('clears the filters and the search box but keeps how the library is shown', () => {
    const { result } = renderFilters('/assets?kind=image&q=cat&sort=oldest&view=grouped');
    expect(result.current.searchInput).toBe('cat');
    expect(result.current.active).toBe(true);

    act(() => result.current.clearAll());

    expect(result.current.searchInput).toBe('');
    expect(result.current.active).toBe(false);
    expect(result.current.search).toBe('?sort=oldest&view=grouped');
  });
});

describe('useAssetList', () => {
  it('sends the cursor and the mark of page 1 with every later page', async () => {
    const calls = stubAssetApi({
      [`GET ${LIST}`]: ({ url }) =>
        url.searchParams.get('cursor') === 'C2'
          ? ok(listBody([assetItem(3)], { total: 3, mark: 'M2' }))
          : ok(listBody([assetItem(1), assetItem(2)], { total: 3, nextCursor: 'C2', mark: 'M1' })),
    });
    const { result } = renderHook(() => useAssetList({ kind: 'image', sort: 'newest' }), {
      wrapper: hookWrapper(),
    });

    await waitFor(() => expect(result.current.items).toHaveLength(2));
    expect(result.current.hasNextPage).toBe(true);
    await act(async () => {
      await result.current.fetchNextPage();
    });

    await waitFor(() =>
      expect(result.current.items.map((item) => item.id)).toEqual(['a1', 'a2', 'a3']),
    );
    expect(result.current.hasNextPage).toBe(false);
    const [first, second] = callsTo(calls, 'GET', LIST);
    expect(first?.url.searchParams.get('pageSize')).toBe('48');
    expect(first?.url.searchParams.get('kind')).toBe('image');
    expect(first?.url.searchParams.has('cursor')).toBe(false);
    expect(first?.url.searchParams.has('mark')).toBe(false);
    expect(second?.url.searchParams.get('cursor')).toBe('C2');
    expect(second?.url.searchParams.get('mark')).toBe('M1');
  });

  it('builds request params from the filters without the defaults', () => {
    const filters = parseFilters(new URLSearchParams('kind=video&favorite=true&q=x&group=upload'));
    expect(listParams(filters)).toEqual({
      kind: 'video',
      favorite: true,
      q: 'x',
      sort: 'newest',
      group: 'upload',
    });
    expect(groupParams(filters)).toEqual({
      kind: 'video',
      favorite: true,
      q: 'x',
      sort: 'newest',
      groupBy: 'workflow',
    });
  });
});

describe('useAssetGroups', () => {
  it('pages groups with page and the mark of page 1', async () => {
    const group = (key: string) => ({
      key,
      title: key,
      count: 1,
      runCount: 1,
      latestAt: '2026-12-01T10:00:00Z',
      items: [assetItem(1)],
    });
    const calls = stubAssetApi({
      'GET /api/v1/assets/groups': ({ url }) =>
        url.searchParams.get('page') === '2'
          ? ok(groupsBody([group('workflow:w2')], 2))
          : ok(groupsBody([group('workflow:w1')], 2)),
    });
    const { result } = renderHook(() => useAssetGroups({ groupBy: 'workflow' }), {
      wrapper: hookWrapper(),
    });

    await waitFor(() => expect(result.current.groups).toHaveLength(1));
    expect(result.current.hasNextPage).toBe(true);
    await act(async () => {
      await result.current.fetchNextPage();
    });

    await waitFor(() => expect(result.current.groups).toHaveLength(2));
    expect(result.current.hasNextPage).toBe(false);
    const [first, second] = callsTo(calls, 'GET', '/api/v1/assets/groups');
    expect(first?.url.searchParams.get('page')).toBe('1');
    expect(first?.url.searchParams.get('itemsPerGroup')).toBe('4');
    expect(second?.url.searchParams.get('page')).toBe('2');
    expect(second?.url.searchParams.get('mark')).toBe('G1');
  });
});

describe('useAssetViewUrl', () => {
  it('reads the view link only when enabled', async () => {
    const calls = stubAssetApi({
      'GET /api/v1/assets/a1/view-url': ok({
        url: 'https://files/a1',
        expiresAt: '2030-01-01T00:00:00Z',
      }),
    });
    const disabled = renderHook(() => useAssetViewUrl('a1', false), { wrapper: hookWrapper() });
    expect(calls).toHaveLength(0);
    disabled.unmount();

    const link = renderHook(() => useAssetViewUrl('a1', true), { wrapper: hookWrapper() });
    await waitFor(() => expect(link.result.current.data?.url).toBe('https://files/a1'));
  });
});

describe('useUpdateAsset', () => {
  function seeded() {
    const client = newClient();
    client.setQueryData(['assets', 'list', { sort: 'newest' }], {
      pages: [listBody([assetItem(1), assetItem(2)])],
      pageParams: [{}],
    });
    return client;
  }
  const favoriteOf = (client: ReturnType<typeof newClient>) =>
    (
      client.getQueryData(['assets', 'list', { sort: 'newest' }]) as {
        pages: Array<{ items: Array<{ id: string; favorite: boolean }> }>;
      }
    ).pages[0]?.items.find((item) => item.id === 'a1')?.favorite;

  it('shows a favourite at once and puts it back when the server refuses', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    stubAssetApi({
      'PATCH /api/v1/assets/a1': async () => {
        await gate;
        return failure(500);
      },
    });
    const client = seeded();
    const { result } = renderHook(() => useUpdateAsset(), {
      wrapper: hookWrapper('/assets', client),
    });

    act(() => result.current.mutate({ id: 'a1', patch: { favorite: true } }));
    await waitFor(() => expect(favoriteOf(client)).toBe(true));
    release();
    await waitFor(() => expect(result.current.isError).toBe(true));

    expect(favoriteOf(client)).toBe(false);
  });

  it('keeps the new favourite and sends only the patch when the server accepts', async () => {
    const calls = stubAssetApi({
      'PATCH /api/v1/assets/a1': ok(assetItem(1, { favorite: true })),
    });
    const client = seeded();
    const { result } = renderHook(() => useUpdateAsset(), {
      wrapper: hookWrapper('/assets', client),
    });

    await act(async () => {
      await result.current.mutateAsync({ id: 'a1', patch: { favorite: true } });
    });

    expect(favoriteOf(client)).toBe(true);
    expect(callsTo(calls, 'PATCH', '/api/v1/assets/a1')[0]?.body).toEqual({ favorite: true });
  });

  it('waits for the answer on a title change instead of showing it first', async () => {
    stubAssetApi({
      'PATCH /api/v1/assets/a1': ok(assetItem(1, { title: 'Folded' })),
    });
    const client = seeded();
    const { result } = renderHook(() => useUpdateAsset(), {
      wrapper: hookWrapper('/assets', client),
    });

    act(() => result.current.mutate({ id: 'a1', patch: { title: 'New' } }));
    const midTitle = (
      client.getQueryData(['assets', 'list', { sort: 'newest' }]) as {
        pages: Array<{ items: Array<{ title: string }> }>;
      }
    ).pages[0]?.items[0]?.title;
    expect(midTitle).toBe('Asset 1');
    await waitFor(() => expect(result.current.isSuccess).toBe(true));
  });
});

describe('useTrashAsset', () => {
  it('answers inUse with the entities on a 409 asset.inUse, and trashes with force on the retry', async () => {
    let attempts = 0;
    const calls = stubAssetApi({
      'DELETE /api/v1/assets/a1': ({ url }) => {
        attempts += 1;
        return url.searchParams.get('force') === 'true'
          ? { status: 204 }
          : failure(409, {
              code: 'asset.inUse',
              usage: { entities: [{ id: 'e1', handle: 'hero', name: 'Hero' }] },
            });
      },
    });
    const { result } = renderHook(() => useTrashAsset(), { wrapper: hookWrapper() });

    let first: unknown;
    await act(async () => {
      first = await result.current.mutateAsync({ id: 'a1' });
    });
    expect(first).toEqual({
      outcome: 'inUse',
      entities: [{ id: 'e1', handle: 'hero', name: 'Hero' }],
    });

    let second: unknown;
    await act(async () => {
      second = await result.current.mutateAsync({ id: 'a1', force: true });
    });
    expect(second).toEqual({ outcome: 'trashed' });
    expect(attempts).toBe(2);
    expect(callsTo(calls, 'DELETE', '/api/v1/assets/a1')[1]?.url.search).toBe('?force=true');
  });

  it('throws on any other failure so the asset stays', async () => {
    stubAssetApi({ 'DELETE /api/v1/assets/a1': failure(500) });
    const { result } = renderHook(() => useTrashAsset(), { wrapper: hookWrapper() });

    await act(async () => {
      await expect(result.current.mutateAsync({ id: 'a1' })).rejects.toMatchObject({ status: 500 });
    });
  });

  it('does not treat a 409 with another code as in use', async () => {
    stubAssetApi({ 'DELETE /api/v1/assets/a1': failure(409, { code: 'other' }) });
    const { result } = renderHook(() => useTrashAsset(), { wrapper: hookWrapper() });

    await act(async () => {
      await expect(result.current.mutateAsync({ id: 'a1' })).rejects.toMatchObject({ status: 409 });
    });
  });
});

describe('useBulkAssets', () => {
  it('returns what succeeded and what was skipped, and refreshes the library', async () => {
    const calls = stubAssetApi({
      'POST /api/v1/assets/bulk': ok({
        succeeded: ['a1'],
        skipped: [{ id: 'a2', reason: 'inUse', usage: { entities: [] } }],
      }),
    });
    const client = newClient();
    const spy = vi.spyOn(client, 'invalidateQueries');
    const wrapper = ({ children }: Readonly<{ children: ReactNode }>) => (
      <QueryClientProvider client={client}>
        <MemoryRouter>{children}</MemoryRouter>
      </QueryClientProvider>
    );
    const { result } = renderHook(() => useBulkAssets(), { wrapper });

    let answer: unknown;
    await act(async () => {
      answer = await result.current.mutateAsync({ ids: ['a1', 'a2'], action: 'trash' });
    });

    expect(answer).toMatchObject({ succeeded: ['a1'], skipped: [{ id: 'a2', reason: 'inUse' }] });
    expect(callsTo(calls, 'POST', '/api/v1/assets/bulk')[0]?.body).toEqual({
      ids: ['a1', 'a2'],
      action: 'trash',
    });
    await waitFor(() =>
      expect(spy).toHaveBeenCalledWith(expect.objectContaining({ queryKey: ['assets'] })),
    );
  });
});

describe('selection', () => {
  const ids = Array.from({ length: 205 }, (_, index) => `a${index}`);

  it('toggles one tile and selects a Shift-click range from the anchor', () => {
    let state = toggleSelection(EMPTY_SELECTION, 'a1', ids, false);
    state = toggleSelection(state, 'a4', ids, true);
    expect([...state.ids]).toEqual(['a1', 'a2', 'a3', 'a4']);
    state = toggleSelection(state, 'a2', ids, false);
    expect(state.ids.has('a2')).toBe(false);
  });

  it('stops at 200 and says the cap was hit', () => {
    const full = selectAll(EMPTY_SELECTION, ids);
    expect(full.ids.size).toBe(MAX_SELECTION);
    expect(full.capped).toBe(true);

    const refused = toggleSelection(full, 'a204', ids, false);
    expect(refused.ids.size).toBe(MAX_SELECTION);
    expect(refused.ids.has('a204')).toBe(false);
    expect(refused.capped).toBe(true);

    const released = toggleSelection(refused, 'a0', ids, false);
    expect(released.ids.size).toBe(MAX_SELECTION - 1);
    expect(released.capped).toBe(false);
  });
});
