import { setToken } from '@flow-cortex/api-client';
import { screen } from '@testing-library/react';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { RunHistoryPage } from '../runHistory/RunHistoryPage';

describe('run history heading link to the batches', () => {
  beforeEach(() => {
    setToken('t', true);
    stubApi({
      'GET /api/v1/features': { status: 200, body: {} },
      'GET /api/v1/runs': { status: 200, body: { items: [], page: 0, size: 20, total: 0 } },
      'GET /api/v1/runs/workflows': { status: 200, body: [] },
      'GET /api/v1/runs/usage-summary': {
        status: 200,
        body: { days: 30, from: '2026-10-10', to: '2026-11-08', runs: 0, failed: 0, failureRate: 0, series: [], topWorkflows: [] },
      },
    });
  });
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('shows a Batches link to /runs/batches', async () => {
    renderRoute('/runs', '/runs', <RunHistoryPage />);

    const link = await screen.findByRole('link', { name: 'Batches' });

    expect(link).toHaveAttribute('href', '/runs/batches');
  });
});
