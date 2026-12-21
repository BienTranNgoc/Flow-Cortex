import { setToken } from '@flow-cortex/api-client';
import { screen, within } from '@testing-library/react';
import i18n from '../../lib/i18n';
import viDashboard from '../../locales/vi/dashboard.json';
import { ADMIN_ME, renderRoute, settled, staffMe, stubApi } from '../../test/fakeApi';
import { DashboardPage } from './DashboardPage';

const RUNS_PATH = 'GET /api/v1/admin/runs';
const DAILY_STATS_PATH = 'GET /api/v1/admin/runs/daily-stats';
const RUN_SUMMARY_PATH = 'GET /api/v1/admin/runs/status-summary';
const RUN_SUMMARY = {
  total: 15,
  running: 3,
  completed: 8,
  failed: 2,
  waitingApproval: 0,
  other: 2,
};

beforeEach(() => setToken('admin-token-dashboard', true));
afterEach(() => {
  setToken(null);
  vi.unstubAllGlobals();
});

describe('DashboardPage', () => {
  it('uses one status summary for totals and fetches the failure list separately', async () => {
    const calls = stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ADMIN_ME },
      'GET /api/v1/users/stats': {
        status: 200,
        body: {
          total: 42,
          active: 30,
          pendingConfirmation: 5,
          locked: 2,
          suspended: 5,
          newLast7Days: 9,
        },
      },
      [RUN_SUMMARY_PATH]: { status: 200, body: RUN_SUMMARY },
      [RUNS_PATH]: {
        status: 200,
        body: {
          items: [
            {
              id: 'run-error',
              workflowName: 'Product Video',
              ownerEmail: 'active@example.com',
              status: 'error',
              startedAt: '2026-10-01T10:00:00Z',
              errorMessage: 'private provider message',
            },
          ],
          page: 0,
          size: 20,
          total: 99,
        },
      },
    });
    renderRoute('/dashboard', '/dashboard', <DashboardPage />);

    expect(await screen.findByText('15')).toBeInTheDocument();
    expect(await screen.findByText('42')).toBeInTheDocument();
    expect(calls.some((call) => call.path === '/api/v1/users')).toBe(false);
    expect(screen.getByText('Total runs')).toBeInTheDocument();
    expect(screen.getByText('New in 7 days')).toBeInTheDocument();
    expect(await screen.findByText('Completed')).toBeInTheDocument();
    expect(screen.getByText('53.3%')).toBeInTheDocument();
    expect(screen.getByText('Other statuses').closest('li')).toHaveTextContent('2');
    expect(
      calls
        .filter((call) => call.path === '/api/v1/admin/runs')
        .map((call) => call.query.get('status')),
    ).toEqual(['error']);
    expect(screen.getByText('Recent failures')).toBeInTheDocument();
    expect(screen.queryByText('private provider message')).not.toBeInTheDocument();
  });

  it('shows a ranking load error instead of an empty result when the request fails', async () => {
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ADMIN_ME },
      'GET /api/v1/admin/workflows': { status: 500 },
      [RUN_SUMMARY_PATH]: { status: 200, body: RUN_SUMMARY },
    });
    renderRoute('/dashboard', '/dashboard', <DashboardPage />);

    expect(await screen.findByText('Could not load workflow rankings.')).toBeInTheDocument();
    expect(screen.queryByText('No workflow activity in the last 7 days.')).not.toBeInTheDocument();
  });

  it('uses the server ranking and displays daily runs without treating an unavailable count as zero', async () => {
    const calls = stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ADMIN_ME },
      'GET /api/v1/admin/workflows': {
        status: 200,
        body: { items: [{ id: 'first', name: 'Recent workflow', runs: 22, runsLast7Days: 6 }] },
      },
      'GET /api/v1/admin/support/requests/open-count': { status: 200, body: { count: 4 } },
      'GET /api/v1/admin/workflow-reports': { status: 500 },
      [DAILY_STATS_PATH]: {
        status: 200,
        body: Array.from({ length: 14 }, (_, index) => ({
          day: `2026-12-${String(index + 1).padStart(2, '0')}`,
          runs: 3,
          failed: 1,
        })),
      },
    });
    const { queryClient } = renderRoute('/dashboard', '/dashboard', <DashboardPage />);
    const workflow = await screen.findByRole('link', { name: 'Recent workflow' });
    expect(workflow.closest('li')).toHaveTextContent('6');
    expect(workflow.closest('li')).not.toHaveTextContent('22');
    const rankingQuery = calls.find((call) => call.path === '/api/v1/admin/workflows')?.query;
    expect(rankingQuery?.get('sort')).toBe('runsLast7Days');
    expect(rankingQuery?.get('size')).toBe('5');
    expect(
      await screen.findByRole('img', { name: 'Daily workflow runs over the last 14 days' }),
    ).toBeInTheDocument();
    await settled(queryClient);
    const metrics = screen.getByRole('region', { name: 'Account statistics' });
    expect(within(metrics).getByText('Needs attention').closest('article')).toHaveTextContent('—');
  });

  it('leaves the user list unread and shows no error for a caller without user.account.view', async () => {
    const calls = stubApi({
      'GET /api/v1/auth/me': {
        status: 200,
        body: staffMe('CUSTOMER_SUPPORT', ['workflow.run.view']),
      },
      [RUN_SUMMARY_PATH]: { status: 200, body: { ...RUN_SUMMARY, total: 7, completed: 0 } },
      [RUNS_PATH]: { status: 200, body: { items: [], page: 0, size: 20, total: 0 } },
    });
    renderRoute('/dashboard', '/dashboard', <DashboardPage />);

    expect((await screen.findAllByText('7')).length).toBeGreaterThan(0);
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(calls.some((call) => call.path.startsWith('/api/v1/users'))).toBe(false);
  });

  describe('in Vietnamese', () => {
    beforeEach(async () => {
      await i18n.changeLanguage('vi');
    });
    afterEach(async () => {
      await i18n.changeLanguage('en');
    });

    it('renders the heading, metric cards, status pills and empty state in Vietnamese', async () => {
      stubApi({
        'GET /api/v1/auth/me': { status: 200, body: ADMIN_ME },
        'GET /api/v1/users/stats': { status: 200, body: {} },
        [RUN_SUMMARY_PATH]: { status: 200, body: { ...RUN_SUMMARY, total: 1200, completed: 1193 } },
        [RUNS_PATH]: { status: 200, body: { items: [], page: 0, size: 20, total: 0 } },
      });
      renderRoute('/dashboard', '/dashboard', <DashboardPage />);

      expect(await screen.findByText(viDashboard.failures.empty)).toBeInTheDocument();
      expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(viDashboard.title);
      expect(screen.getByText(viDashboard.eyebrow)).toBeInTheDocument();
      expect(screen.getByText(viDashboard.failures.emptyHint)).toBeInTheDocument();
      expect(screen.getByText(viDashboard.metrics.totalRuns)).toBeInTheDocument();
      expect(screen.getByText(viDashboard.metrics.newUsersHint)).toBeInTheDocument();
      expect(await screen.findByText(viDashboard.runStatus.failed)).toBeInTheDocument();
      expect(screen.getAllByText('1.200').length).toBeGreaterThan(0);
      expect(screen.getByRole('link', { name: viDashboard.runStatus.viewRuns })).toHaveAttribute(
        'href',
        '/runs',
      );
      expect(await screen.findByRole('button', { name: viDashboard.refresh })).toBeInTheDocument();
    });
  });
});
