import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import type { FakeReply } from '../../../test/fakeApi';
import { failure, newClient, ok, stubAssetApi, USAGE } from '../assetFixtures';
import { UsageMeter } from './UsageMeter';

const GB = 1024 * 1024 * 1024;

afterEach(() => {
  vi.unstubAllGlobals();
});

function show(usage: FakeReply | (() => FakeReply | Promise<FakeReply>), trash = false) {
  stubAssetApi({
    'GET /api/v1/assets/usage': typeof usage === 'function' ? () => usage() : usage,
    'GET /api/v1/features': ok({ trash }),
  });
  render(
    <QueryClientProvider client={newClient()}>
      <MemoryRouter>
        <UsageMeter />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

const used = (usedBytes: number) => ok({ ...USAGE, uploads: { usedBytes, maxBytes: 5 * GB } });

describe('UsageMeter', () => {
  it('shows the upload storage used of the limit and what counts', async () => {
    show(used(GB), true);

    expect(await screen.findByText('1 GB of 5 GB used')).toBeInTheDocument();
    const meter = screen.getByRole('meter', { name: 'Storage used' });
    expect(meter).toHaveAttribute('aria-valuenow', '20');
    expect(screen.getByText(/Only files you upload count, Trash included/)).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'Trash' })).toHaveAttribute('href', '/trash');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('does not read as full while room is left, and links no Trash that is off', async () => {
    show(used(5 * GB - 1));

    expect(await screen.findByRole('meter')).toHaveAttribute('aria-valuenow', '99');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Trash' })).not.toBeInTheDocument();
  });

  it('says that uploads are blocked, runs still work and how to free room when full', async () => {
    show(used(5 * GB));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'There is no room for more uploads. Delete files you uploaded for good to free space. Workflows still run and AI results are still saved.',
    );
    expect(screen.getByRole('meter')).toHaveAttribute('aria-valuenow', '100');
  });

  it('shows a busy region while loading', () => {
    show(() => new Promise<FakeReply>(() => undefined));

    expect(screen.getAllByText('Loading storage use').length).toBeGreaterThan(0);
  });

  it('offers Retry when the read failed', async () => {
    let reads = 0;
    show(() => {
      reads += 1;
      return reads === 1 ? failure(500) : used(0);
    });
    const user = userEvent.setup();

    expect(await screen.findByText('Could not load storage use.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('0 B of 5 GB used')).toBeInTheDocument();
  });
});
