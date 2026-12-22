import { setToken } from '@flow-cortex/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi } from '../../../test/fakeApi';
import { stubModalDialog } from '../../../test/modalDialog';
import { MemoryTab } from './MemoryTab';

const ENTRY = {
  id: 'm1',
  runId: 'run-1',
  stepOrder: 1,
  kind: 'text',
  title: 'Launch caption',
  previewText: 'A caption worth keeping',
  sizeBytes: 120,
  resultAt: '2026-11-20T08:00:00Z',
  pinned: false,
};

const BUCKETS = { lt1mb: 0, '1to50mb': 0, gt50mb: 0 };

function memoryPage(items: unknown[]) {
  return {
    status: 200,
    body: { items, total: items.length, page: 0, pageSize: 20, pinned: [], sizeBuckets: BUCKETS },
  };
}

/** Answers with the entry unless the last request carried a search text. */
function stubMemory(withEntries = true) {
  return stubApi({
    'GET /api/v1/drive/memory': () => {
      const last = String(vi.mocked(fetch).mock.calls.at(-1)?.[0] ?? '');
      const searched = new URL(last, 'http://x').searchParams.has('q');
      return memoryPage(withEntries && !searched ? [ENTRY] : []);
    },
  });
}

describe('MemoryTab empty states', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    setToken('t', true);
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('shows row placeholders in a busy region, with the loading label, while Memory loads', () => {
    stubApi({ 'GET /api/v1/drive/memory': () => new Promise(() => {}) });
    const { container } = renderRoute('/drive', '/drive', <MemoryTab />);

    const busy = container.querySelector('[aria-busy="true"]') as HTMLElement;
    expect(busy).not.toBeNull();
    expect(busy).toHaveAttribute('role', 'status');
    expect(busy).toHaveTextContent('Loading…');
    expect(busy.querySelector('.skeleton-row')).not.toBeNull();
  });

  it('shows one line and no action when Memory is empty and nothing is filtered', async () => {
    stubMemory(false);
    renderRoute('/drive', '/drive', <MemoryTab />);

    expect(await screen.findByText('No results in your memory yet')).toBeInTheDocument();
    const block = screen.getByText('No results in your memory yet').closest('.status-block');
    expect(block).not.toBeNull();
    expect(within(block as HTMLElement).queryByRole('button')).not.toBeInTheDocument();
  });

  it('shows one line and a Clear filters action when a search matches nothing, and the action restores the entries', async () => {
    stubMemory();
    const user = userEvent.setup();
    renderRoute('/drive', '/drive', <MemoryTab />);
    expect(await screen.findByText('Launch caption')).toBeInTheDocument();

    await user.type(screen.getByRole('searchbox', { name: 'Search titles' }), 'zzz');

    const message = await screen.findByText('No result matches');
    const block = message.closest('.status-block') as HTMLElement;
    expect(within(block).getAllByRole('button')).toHaveLength(1);
    await user.click(within(block).getByRole('button', { name: 'Clear filters' }));

    expect(await screen.findByText('Launch caption')).toBeInTheDocument();
    expect(screen.getByRole('searchbox', { name: 'Search titles' })).toHaveValue('');
    expect(screen.queryByText('No result matches')).not.toBeInTheDocument();
  });
});
