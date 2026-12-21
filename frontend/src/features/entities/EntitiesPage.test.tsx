import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import i18n from '../../lib/i18n';
import { stubModalDialog } from '../../test/modalDialog';
import { EntityDetailPage } from './EntityDetailPage';
import { EntitiesPage } from './EntitiesPage';
import {
  callsTo,
  entityItem,
  entityListBody,
  entityRun,
  entityRunsBody,
  failure,
  noContent,
  ok,
  renderAt,
  stubEntityApi,
} from './entityFixtures';

const LIST = '/api/v1/entities';
let restoreDialog: () => void;

beforeEach(() => {
  restoreDialog = stubModalDialog();
});

afterEach(async () => {
  restoreDialog();
  vi.unstubAllGlobals();
  await act(async () => {
    await i18n.changeLanguage('en');
  });
});

const currentLocation = () => screen.getByTestId('location').textContent;

function show(url = '/entities') {
  return renderAt(
    url,
    <EntitiesPage />,
    '/entities',
    <>
      <Route path="/entities/new" element={<p>create-page</p>} />
      <Route path="/entities/:entityId" element={<EntityDetailPage />} />
      <Route path="/entities/:entityId/edit" element={<p>edit-page</p>} />
    </>,
  );
}

describe('EntitiesPage states', () => {
  it('shows skeletons in a busy region while loading', () => {
    stubEntityApi({ [`GET ${LIST}`]: () => new Promise(() => undefined) });
    const { container } = show();

    expect(container.querySelector('[aria-busy="true"]')).toBeInTheDocument();
    expect(screen.getByText('Loading entities')).toBeInTheDocument();
  });

  it('shows first-visit empty state with Create CTA and zero placeholder cards when workspace has no entities', async () => {
    stubEntityApi({ [`GET ${LIST}`]: ok(entityListBody([])) });
    show();

    expect(
      await screen.findByText(
        'No entities yet. Create a brand, product, character or voice to reuse across runs.',
      ),
    ).toBeInTheDocument();
    const cta = screen.getByRole('link', { name: 'Create your first entity' });
    expect(cta).toHaveAttribute('href', '/entities/new');
    expect(screen.queryByRole('article')).not.toBeInTheDocument();
  });

  it('shows filtered empty state and restores list when Clear filters is clicked', async () => {
    stubEntityApi({
      [`GET ${LIST}`]: (call) =>
        call.url.searchParams.has('q')
          ? ok(
              entityListBody([], {
                counts: { brand: 1, product: 0, character: 0, voice: 0 },
              }),
            )
          : ok(entityListBody([entityItem(1, { name: 'Aurora Studio' })])),
    });
    const user = userEvent.setup();
    show('/entities?kind=product&q=missing');

    expect(await screen.findByText('No entities match these filters.')).toBeInTheDocument();
    const clearButtons = screen.getAllByRole('button', { name: 'Clear filters' });
    const firstClear = clearButtons[0];
    expect(firstClear).toBeDefined();
    if (firstClear) await user.click(firstClear);

    expect(await screen.findByRole('link', { name: 'Aurora Studio' })).toBeInTheDocument();
    expect(currentLocation()).toBe('/entities');
  });

  it('shows error state and retries the same request', async () => {
    let attempts = 0;
    const calls = stubEntityApi({
      [`GET ${LIST}`]: () => {
        attempts += 1;
        return attempts === 1
          ? failure(500)
          : ok(entityListBody([entityItem(1, { name: 'Recovered Brand' })]));
      },
    });
    const user = userEvent.setup();
    show('/entities?kind=brand');

    expect(await screen.findByText('Could not load entities. Try again.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByRole('link', { name: 'Recovered Brand' })).toBeInTheDocument();
    const [first, second] = callsTo(calls, 'GET', LIST);
    expect(second?.url.search).toBe(first?.url.search);
  });
});

describe('EntitiesPage filters, navigation and overflow rendering', () => {
  it('shows kind tab counts, filters by kind and resets page to 0 on filter change', async () => {
    const calls = stubEntityApi({
      [`GET ${LIST}`]: ok(
        entityListBody([entityItem(1)], {
          counts: { brand: 3, product: 2, character: 1, voice: 4 },
        }),
      ),
    });
    const user = userEvent.setup();
    show('/entities?page=2');

    expect(await screen.findByRole('button', { name: 'All (10)' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Brand (3)' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Product (2)' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Character (1)' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Voice (4)' })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Product (2)' }));

    await waitFor(() => expect(currentLocation()).toBe('/entities?kind=product'));
    await waitFor(() => {
      const latest = callsTo(calls, 'GET', LIST).at(-1);
      expect(latest?.url.searchParams.get('kind')).toBe('product');
      expect(latest?.url.searchParams.get('page')).toBe('0');
    });
  });

  it('preserves URL filter params across opening detail and clicking Back', async () => {
    const item = entityItem(1, { id: 'e1', name: 'Serum Vitamin C', kind: 'product' });
    stubEntityApi({
      [`GET ${LIST}`]: ok(entityListBody([item])),
      'GET /api/v1/entities/e1': ok(item),
      'GET /api/v1/entities/e1/runs': ok(entityRunsBody([])),
      'GET /api/v1/assets/asset-1/view-url': ok({
        url: 'https://cdn.example/img1.png',
        expiresAt: '2030-01-01T00:00:00Z',
      }),
    });
    const user = userEvent.setup();
    show('/entities?kind=product&q=serum');

    const link = await screen.findByRole('link', { name: 'Serum Vitamin C' });
    await user.click(link);

    expect(await screen.findByRole('heading', { name: 'Serum Vitamin C' })).toBeInTheDocument();
    await user.click(screen.getByRole('link', { name: 'Back to entities' }));

    await waitFor(() => expect(currentLocation()).toBe('/entities?kind=product&q=serum'));
    expect(await screen.findByRole('link', { name: 'Serum Vitamin C' })).toBeInTheDocument();
  });

  it('renders 85+ char Vietnamese names and 12+ tags with +X overflow chip cleanly', async () => {
    const longVietnameseName =
      'Thương hiệu Mỹ phẩm Thiên nhiên Cao cấp Việt Nam Chuyên biệt cho Da nhạy cảm và Dưỡng ẩm Sâu 2026';
    expect(longVietnameseName.length).toBeGreaterThan(85);
    const twelveTags = Array.from({ length: 12 }, (_, idx) => `nhan-${idx + 1}`);
    stubEntityApi({
      [`GET ${LIST}`]: ok(
        entityListBody([entityItem(1, { name: longVietnameseName, tags: twelveTags })]),
      ),
    });
    show();

    expect(await screen.findByRole('link', { name: longVietnameseName })).toBeInTheDocument();
    expect(screen.getByText('nhan-1')).toBeInTheDocument();
    expect(screen.getByText('nhan-4')).toBeInTheDocument();
    expect(screen.queryByText('nhan-5')).not.toBeInTheDocument();
    expect(screen.getByText('+8')).toBeInTheDocument();
  });
});

describe('EntitiesPage trash flow and i18n', () => {
  it('opens Trash dialog from card; Cancel keeps entity and Confirm deletes and refreshes list', async () => {
    let deleted = false;
    const item = entityItem(1, { id: 'e1', name: 'Old Brand' });
    const calls = stubEntityApi({
      [`GET ${LIST}`]: () => ok(entityListBody(deleted ? [] : [item])),
      'DELETE /api/v1/entities/e1': () => {
        deleted = true;
        return noContent();
      },
    });
    const user = userEvent.setup();
    show();

    await screen.findByRole('link', { name: 'Old Brand' });

    await user.click(screen.getByRole('button', { name: 'Actions for Old Brand' }));
    await user.keyboard('{End}{Enter}');
    const cancelDialog = screen.getByRole('dialog');
    await user.click(within(cancelDialog).getByRole('button', { name: 'Cancel' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(callsTo(calls, 'DELETE', '/api/v1/entities/e1')).toHaveLength(0);
    expect(screen.getByRole('link', { name: 'Old Brand' })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Actions for Old Brand' }));
    await user.click(screen.getByRole('menuitem', { name: 'Move to Trash' }));
    const confirmDialog = screen.getByRole('dialog');
    await user.click(within(confirmDialog).getByRole('button', { name: 'Move to Trash' }));

    await waitFor(() => expect(callsTo(calls, 'DELETE', '/api/v1/entities/e1')).toHaveLength(1));
    expect(await screen.findByRole('status')).toHaveTextContent('"Old Brand" moved to the Trash.');
  });

  it('queries linked runs and displays the used-in-runs warning when trashing from a card', async () => {
    const item = entityItem(1, { id: 'e1', name: 'Active Brand' });
    const calls = stubEntityApi({
      [`GET ${LIST}`]: ok(entityListBody([item])),
      'GET /api/v1/entities/e1/runs': ok(
        entityRunsBody([entityRun(1), entityRun(2), entityRun(3)], { total: 3 }),
      ),
    });
    const user = userEvent.setup();
    show();

    await screen.findByRole('link', { name: 'Active Brand' });
    await user.click(screen.getByRole('button', { name: 'Actions for Active Brand' }));
    await user.click(screen.getByRole('menuitem', { name: 'Move to Trash' }));

    const dialog = screen.getByRole('dialog', { name: 'Move entity to Trash?' });
    expect(await within(dialog).findByText(/Used in 3 runs/i)).toBeInTheDocument();
    expect(callsTo(calls, 'GET', '/api/v1/entities/e1/runs')).toHaveLength(1);
  });

  it('switches cleanly between en and vi with zero raw translation keys', async () => {
    stubEntityApi({ [`GET ${LIST}`]: ok(entityListBody([entityItem(1)])) });
    const { container } = show();

    expect(await screen.findByRole('heading', { name: 'Entities' })).toBeInTheDocument();
    expect(container.textContent).not.toMatch(/\bentities\.[a-z]+/i);

    await act(async () => {
      await i18n.changeLanguage('vi');
    });

    expect(await screen.findByRole('heading', { name: 'Thực thể' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Tạo thực thể' })).toBeInTheDocument();
    expect(container.textContent).not.toMatch(/\bentities\.[a-z]+/i);
  });
});
