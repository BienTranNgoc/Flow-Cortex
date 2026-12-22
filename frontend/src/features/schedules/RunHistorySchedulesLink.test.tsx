import { setToken } from '@flow-cortex/api-client';
import { screen, waitFor } from '@testing-library/react';
import { renderRoute, settled, stubApi } from '../../test/fakeApi';
import { RunHistoryPage } from '../runHistory/RunHistoryPage';
import { FEATURES_URL } from './schedulesFixtures';

function stubHistory(schedules: boolean) {
  return stubApi({
    [`GET ${FEATURES_URL}`]: { status: 200, body: { schedules } },
    'GET /api/v1/runs': { status: 200, body: { items: [], page: 0, size: 20, total: 0 } },
    'GET /api/v1/runs/workflows': { status: 200, body: [] },
    'GET /api/v1/runs/usage-summary': {
      status: 200,
      body: { days: 30, from: '2026-10-10', to: '2026-11-08', runs: 0, failed: 0, failureRate: 0, series: [], topWorkflows: [] },
    },
  });
}

describe('run history heading link to the schedules', () => {
  beforeEach(() => {
    setToken('t', true);
  });
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('shows a Schedules link to /runs/schedules while the flag is on', async () => {
    stubHistory(true);
    renderRoute('/runs', '/runs', <RunHistoryPage />);

    const link = await screen.findByRole('link', { name: 'Schedules' });
    expect(link).toHaveAttribute('href', '/runs/schedules');
  });

  it('shows no Schedules link while the flag is off', async () => {
    stubHistory(false);
    const { queryClient } = renderRoute('/runs', '/runs', <RunHistoryPage />);

    await settled(queryClient);
    await waitFor(() => expect(screen.getByRole('button', { name: /export/i })).toBeInTheDocument());
    expect(screen.queryByRole('link', { name: 'Schedules' })).not.toBeInTheDocument();
  });
});
