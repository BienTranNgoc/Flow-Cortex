import { setToken } from '@flow-cortex/api-client';
import { cleanup, render, screen } from '@testing-library/react';
import { App } from '../../App';
import { stubApi } from '../../test/fakeApi';
import { LIST_URL, ONE_URL, ROWS_URL, batch, pageOf } from './batchesFixtures';

vi.mock('../workflow/RunProgressPage', () => ({
  RunProgressPage: () => <p>Run page</p>,
}));

const SIGNED_IN = {
  'GET /api/v1/auth/me': {
    status: 200,
    body: { id: 'u1', email: 'member1@flowcortex.dev', name: 'Member One', role: 'MEMBER' },
  },
  'GET /api/v1/notifications/unread-count': { status: 200, body: { unreadCount: 0 } },
  'GET /api/v1/features': { status: 200, body: {} },
  'GET /api/v1/auth/profile/preferences': {
    status: 200,
    body: {
      ui: {},
      privacy: { profile: 'everyone', activity: 'everyone', message: 'everyone', stats: 'show' },
    },
  },
  'GET /api/v1/profile/images': { status: 200, body: {} },
  'GET /api/v1/runs/tray': { status: 200, body: { active: [], recent: [] } },
  [`GET ${LIST_URL}`]: pageOf([batch()]),
  [`GET ${ONE_URL}`]: { status: 200, body: batch() },
  [`GET ${ROWS_URL}`]: pageOf([], 0, 0, 50),
};

describe('batch routes', () => {
  beforeEach(() => {
    stubApi(SIGNED_IN);
    setToken('t', true);
  });
  afterEach(() => {
    // Unmount first: clearing the token would re-render the mounted app outside act.
    cleanup();
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('renders the batch list at /runs/batches and not the run page', async () => {
    window.history.pushState({}, '', '/runs/batches');

    render(<App />);

    expect(await screen.findByRole('progressbar', { name: 'Rows completed' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Batches' })).toHaveAttribute('aria-current', 'page');
    expect(screen.queryByText('Run page')).not.toBeInTheDocument();
  });

  it('renders the batch detail at /runs/batches/:batchId and not the run page', async () => {
    window.history.pushState({}, '', '/runs/batches/b1');

    render(<App />);

    expect(await screen.findByRole('progressbar')).toBeInTheDocument();
    expect(screen.queryByText('Run page')).not.toBeInTheDocument();
  });

  it('still renders the run page at /runs/:runId', async () => {
    window.history.pushState({}, '', '/runs/r1');

    render(<App />);

    expect(await screen.findByText('Run page')).toBeInTheDocument();
  });
});
