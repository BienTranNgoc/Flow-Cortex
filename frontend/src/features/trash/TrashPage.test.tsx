import { setToken } from '@flow-cortex/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { TrashPage } from './TrashPage';

describe('TrashPage (Recently deleted)', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('lists deleted items and restores an item', async () => {
    const user = userEvent.setup();
    const calls: string[] = [];
    stubApi({
      'GET /api/v1/trash': {
        status: 200,
        body: {
          items: [
            {
              type: 'asset',
              id: 'a1',
              name: 'Demo Banner.png',
              location: '/assets',
              deletedAt: '2026-12-22T10:00:00Z',
              expiresAt: '2027-01-21T10:00:00Z',
              remainingDays: 29,
            },
          ],
          page: 0,
          size: 50,
          total: 1,
          counts: { asset: 1 },
        },
      },
      'POST /api/v1/trash/restore': () => {
        calls.push('restore');
        return {
          status: 200,
          body: { succeeded: [{ type: 'asset', id: 'a1' }], skipped: [] },
        };
      },
    });

    renderRoute('/trash', '/trash', <TrashPage />);

    expect(await screen.findByText('Demo Banner.png')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Restore' }));
    expect(await screen.findByRole('status')).toHaveTextContent('Restored "Demo Banner.png".');
    expect(calls).toHaveLength(1);
  });

  it('asks confirmation before permanently deleting an item', async () => {
    const user = userEvent.setup();
    const purged: string[] = [];
    stubApi({
      'GET /api/v1/trash': {
        status: 200,
        body: {
          items: [
            {
              type: 'entity',
              id: 'e1',
              name: 'Brand Alpha',
              location: '/entities',
              deletedAt: '2026-12-22T10:00:00Z',
              expiresAt: '2027-01-21T10:00:00Z',
              remainingDays: 29,
            },
          ],
          page: 0,
          size: 50,
          total: 1,
          counts: { entity: 1 },
        },
      },
      'POST /api/v1/trash/purge': () => {
        purged.push('purge');
        return {
          status: 200,
          body: { succeeded: [{ type: 'entity', id: 'e1' }], skipped: [] },
        };
      },
    });

    renderRoute('/trash', '/trash', <TrashPage />);

    expect(await screen.findByText('Brand Alpha')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Delete forever' }));
    const dialog = await screen.findByRole('dialog');
    await user.click(within(dialog).getByRole('button', { name: 'Delete forever' }));
    expect(await screen.findByRole('status')).toHaveTextContent('Permanently deleted "Brand Alpha".');
    expect(purged).toHaveLength(1);
  });

  it('shows empty state when nothing is in trash', async () => {
    stubApi({
      'GET /api/v1/trash': {
        status: 200,
        body: { items: [], page: 0, size: 50, total: 0, counts: {} },
      },
    });

    renderRoute('/trash', '/trash', <TrashPage />);

    expect(await screen.findByText('No recently deleted items.')).toBeInTheDocument();
  });
});
