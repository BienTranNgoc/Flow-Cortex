import { act, fireEvent, render, renderHook, screen, waitFor } from '@testing-library/react';
import { Link, MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { SEARCH_MAX } from '../entitiesApi';
import {
  callsTo,
  entityItem,
  entityListBody,
  entityRestoreBody,
  entityRun,
  entityRunsBody,
  entityVersion,
  entityVersionDetailBody,
  entityVersionsBody,
  hookWrapper,
  newClient,
  noContent,
  ok,
  stubEntityApi,
} from '../entityFixtures';
import { useEntityFilters } from './useEntityFilters';
import {
  useCreateEntity,
  useDeleteEntity,
  useRestoreEntityVersion,
  useUpdateEntity,
} from './useEntityMutations';
import {
  useEntity,
  useEntityCategories,
  useEntityLabels,
  useEntityList,
  useEntityRuns,
  useEntityTags,
  useEntityVersionDetail,
  useEntityVersions,
} from './useEntityQueries';
import { useUnsavedNavigationGuard } from './useUnsavedNavigationGuard';

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('useEntityFilters', () => {
  it('parses URL search params and falls back cleanly on invalid values', () => {
    const { result } = renderHook(() => useEntityFilters(), {
      wrapper: hookWrapper('/entities?kind=bogus&page=-3&q=  hello  &tag=promo&category=Skin'),
    });

    expect(result.current.filters).toEqual({
      kind: 'all',
      q: 'hello',
      tag: 'promo',
      category: 'Skin',
      page: 0,
    });
    expect(result.current.hasActiveFilters).toBe(true);
  });

  it('resets page to 0 when any filter changes and preserves filters when paging', () => {
    const { result } = renderHook(() => useEntityFilters(), {
      wrapper: hookWrapper('/entities?kind=brand&page=3'),
    });

    expect(result.current.filters.page).toBe(3);

    act(() => result.current.setTag('vip'));
    expect(result.current.filters.tag).toBe('vip');
    expect(result.current.filters.page).toBe(0);

    act(() => result.current.setPage(2));
    expect(result.current.filters.page).toBe(2);
    expect(result.current.filters.kind).toBe('brand');
    expect(result.current.filters.tag).toBe('vip');

    act(() => result.current.setQuery('x'.repeat(SEARCH_MAX + 20)));
    expect(result.current.filters.q).toHaveLength(SEARCH_MAX);
    expect(result.current.filters.page).toBe(0);

    act(() => result.current.setCategory('Beauty'));
    expect(result.current.filters.category).toBe('Beauty');
    expect(result.current.filters.page).toBe(0);

    act(() => result.current.clearFilters());
    expect(result.current.filters).toEqual({
      kind: 'all',
      q: '',
      tag: '',
      category: '',
      page: 0,
    });
    expect(result.current.hasActiveFilters).toBe(false);
  });
});

describe('entity query hooks', () => {
  it('fetches entity list, detail, versions, version detail, runs and suggestions', async () => {
    const e1 = entityItem(1, { version: 2 });
    const calls = stubEntityApi({
      'GET /api/v1/entities': ok(entityListBody([e1])),
      'GET /api/v1/entities/e1': ok(e1),
      'GET /api/v1/entities/e1/versions': ok(entityVersionsBody([entityVersion(2, { current: true })])),
      'GET /api/v1/entities/e1/versions/1': ok(entityVersionDetailBody(entityItem(1, { version: 1 }), { current: false })),
      'GET /api/v1/entities/e1/runs': ok(entityRunsBody([entityRun(1)])),
    });

    const client = newClient();
    const wrapper = hookWrapper('/entities', client);

    const list = renderHook(
      () => useEntityList({ kind: 'brand', q: 'Brand', tag: '', category: '', page: 0 }),
      { wrapper },
    );
    const detail = renderHook(() => useEntity('e1'), { wrapper });
    const versions = renderHook(() => useEntityVersions('e1', 0), { wrapper });
    const versionDetail = renderHook(() => useEntityVersionDetail('e1', 1, true), { wrapper });
    const skippedDetail = renderHook(() => useEntityVersionDetail('e1', 1, false), { wrapper });
    const runs = renderHook(() => useEntityRuns('e1', 0), { wrapper });
    const tags = renderHook(() => useEntityTags('la'), { wrapper });
    const categories = renderHook(() => useEntityCategories('Cos'), { wrapper });
    const labels = renderHook(() => useEntityLabels('logo', 'Pri'), { wrapper });

    await waitFor(() => {
      expect(list.result.current.isSuccess).toBe(true);
      expect(detail.result.current.isSuccess).toBe(true);
      expect(versions.result.current.isSuccess).toBe(true);
      expect(versionDetail.result.current.isSuccess).toBe(true);
      expect(runs.result.current.isSuccess).toBe(true);
      expect(tags.result.current.isSuccess).toBe(true);
      expect(categories.result.current.isSuccess).toBe(true);
      expect(labels.result.current.isSuccess).toBe(true);
    });

    expect(skippedDetail.result.current.fetchStatus).toBe('idle');
    expect(list.result.current.data?.items).toHaveLength(1);
    expect(callsTo(calls, 'GET', '/api/v1/entities')[0]?.url.searchParams.get('kind')).toBe('brand');
    expect(callsTo(calls, 'GET', '/api/v1/entities/labels')[0]?.url.searchParams.get('role')).toBe(
      'logo',
    );
  });
});

describe('entity mutation hooks', () => {
  it('creates, updates, restores (returning droppedParts) and deletes entities', async () => {
    const created = entityItem(10, { id: 'e10', version: 1 });
    const updated = entityItem(10, { id: 'e10', name: 'Renamed', version: 2 });
    const restored = entityRestoreBody(entityItem(10, { id: 'e10', version: 3 }), {
      droppedParts: [{ assetId: 'gone-1', role: 'logo', label: 'Old logo' }],
    });

    const calls = stubEntityApi({
      'POST /api/v1/entities': ok(created, 201),
      'PATCH /api/v1/entities/e10': ok(updated),
      'POST /api/v1/entities/e10/versions/1/restore': ok(restored),
      'DELETE /api/v1/entities/e10': noContent(),
    });

    const client = newClient();
    const wrapper = hookWrapper('/entities', client);

    const createHook = renderHook(() => useCreateEntity(), { wrapper });
    const updateHook = renderHook(() => useUpdateEntity(), { wrapper });
    const restoreHook = renderHook(() => useRestoreEntityVersion(), { wrapper });
    const deleteHook = renderHook(() => useDeleteEntity(), { wrapper });

    const c = await createHook.result.current.mutateAsync({ kind: 'brand', name: 'Brand 10' });
    expect(c.id).toBe('e10');

    const u = await updateHook.result.current.mutateAsync({
      id: 'e10',
      body: { baseVersion: 1, name: 'Renamed' },
    });
    expect(u.version).toBe(2);

    const r = await restoreHook.result.current.mutateAsync({
      id: 'e10',
      version: 1,
      baseVersion: 2,
    });
    expect(r.version).toBe(3);
    expect(r.droppedParts).toHaveLength(1);
    expect(
      callsTo(calls, 'POST', '/api/v1/entities/e10/versions/1/restore')[0]?.body,
    ).toEqual({ baseVersion: 2 });

    await deleteHook.result.current.mutateAsync('e10');
    expect(callsTo(calls, 'DELETE', '/api/v1/entities/e10')).toHaveLength(1);
  });
});

describe('useUnsavedNavigationGuard', () => {
  function GuardHarness({
    dirty,
    onAction,
  }: Readonly<{ dirty: boolean; onAction: () => void }>) {
    const guard = useUnsavedNavigationGuard(dirty);
    const location = useLocation();
    return (
      <div
        onClick={(e) => {
          if (e.target instanceof Element && e.target.closest('a[href]')) e.preventDefault();
        }}
      >
        <output data-testid="loc">{`${location.pathname}${location.search}`}</output>
        <output data-testid="pending">{String(guard.pending)}</output>
        <Link to="/assets">Go assets</Link>
        <Link to="/entities/new">Same URL</Link>
        <a href="/assets" target="_blank" rel="noreferrer">
          Blank link
        </a>
        <a href="/file.txt" download>
          Download link
        </a>
        <a href="https://example.com/out">External link</a>
        <button type="button" onClick={() => guard.guardAction(onAction)}>
          Cancel
        </button>
        <button type="button" onClick={guard.confirmLeave}>
          Discard
        </button>
        <button type="button" onClick={guard.cancelLeave}>
          Stay
        </button>
      </div>
    );
  }

  it('intercepts internal links and guardAction when dirty, and navigates on confirmLeave', () => {
    const onAction = vi.fn();
    render(
      <MemoryRouter initialEntries={['/entities/new']}>
        <Routes>
          <Route path="/entities/new" element={<GuardHarness dirty onAction={onAction} />} />
          <Route path="/assets" element={<output data-testid="loc">/assets</output>} />
        </Routes>
      </MemoryRouter>,
    );

    fireEvent.click(screen.getByRole('link', { name: 'Go assets' }));
    expect(screen.getByTestId('pending')).toHaveTextContent('true');
    expect(screen.getByTestId('loc')).toHaveTextContent('/entities/new');

    fireEvent.click(screen.getByRole('button', { name: 'Stay' }));
    expect(screen.getByTestId('pending')).toHaveTextContent('false');
    expect(screen.getByTestId('loc')).toHaveTextContent('/entities/new');

    fireEvent.click(screen.getByRole('link', { name: 'Go assets' }));
    expect(screen.getByTestId('pending')).toHaveTextContent('true');
    fireEvent.click(screen.getByRole('button', { name: 'Discard' }));
    expect(screen.getByTestId('loc')).toHaveTextContent('/assets');
  });

  it('ignores _blank, download, external, modifier clicks and same-URL links', () => {
    const onAction = vi.fn();
    render(
      <MemoryRouter initialEntries={['/entities/new']}>
        <Routes>
          <Route path="/entities/new" element={<GuardHarness dirty onAction={onAction} />} />
          <Route path="/assets" element={<output data-testid="loc">/assets</output>} />
        </Routes>
      </MemoryRouter>,
    );

    fireEvent.click(screen.getByRole('link', { name: 'Same URL' }));
    expect(screen.getByTestId('pending')).toHaveTextContent('false');

    fireEvent.click(screen.getByRole('link', { name: 'Blank link' }));
    expect(screen.getByTestId('pending')).toHaveTextContent('false');

    fireEvent.click(screen.getByRole('link', { name: 'Download link' }));
    expect(screen.getByTestId('pending')).toHaveTextContent('false');

    fireEvent.click(screen.getByRole('link', { name: 'External link' }));
    expect(screen.getByTestId('pending')).toHaveTextContent('false');

    fireEvent.click(screen.getByRole('link', { name: 'Go assets' }), { ctrlKey: true });
    expect(screen.getByTestId('pending')).toHaveTextContent('false');

    fireEvent.click(screen.getByRole('link', { name: 'Go assets' }), { button: 1 });
    expect(screen.getByTestId('pending')).toHaveTextContent('false');
  });

  it('guards programmatic actions when dirty and runs immediately when clean', () => {
    const onAction = vi.fn();
    const { rerender } = render(
      <MemoryRouter initialEntries={['/entities/new']}>
        <Routes>
          <Route path="/entities/new" element={<GuardHarness dirty onAction={onAction} />} />
        </Routes>
      </MemoryRouter>,
    );

    fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(onAction).not.toHaveBeenCalled();
    expect(screen.getByTestId('pending')).toHaveTextContent('true');

    fireEvent.click(screen.getByRole('button', { name: 'Discard' }));
    expect(onAction).toHaveBeenCalledTimes(1);

    rerender(
      <MemoryRouter initialEntries={['/entities/new']}>
        <Routes>
          <Route path="/entities/new" element={<GuardHarness dirty={false} onAction={onAction} />} />
        </Routes>
      </MemoryRouter>,
    );

    fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(onAction).toHaveBeenCalledTimes(2);
    expect(screen.getByTestId('pending')).toHaveTextContent('false');
  });

  it('calls preventDefault on beforeunload only while dirty', () => {
    const onAction = vi.fn();
    const { rerender } = render(
      <MemoryRouter initialEntries={['/entities/new']}>
        <Routes>
          <Route path="/entities/new" element={<GuardHarness dirty onAction={onAction} />} />
        </Routes>
      </MemoryRouter>,
    );

    const dirtyEvent = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(dirtyEvent);
    expect(dirtyEvent.defaultPrevented).toBe(true);

    rerender(
      <MemoryRouter initialEntries={['/entities/new']}>
        <Routes>
          <Route path="/entities/new" element={<GuardHarness dirty={false} onAction={onAction} />} />
        </Routes>
      </MemoryRouter>,
    );

    const cleanEvent = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(cleanEvent);
    expect(cleanEvent.defaultPrevented).toBe(false);
  });
});
