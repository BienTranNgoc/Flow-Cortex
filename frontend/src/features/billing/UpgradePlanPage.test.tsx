import { setToken } from '@flow-cortex/api-client';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, useLocation } from 'react-router-dom';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { PLANS, plans, RUNNING, runningPlan } from '../../test/planFixtures';
import { FEATURES, features, order } from '../../test/topupFixtures';
import { addVietnamMonth } from './plans';
import { UpgradePlanPage } from './UpgradePlanPage';

function Where() {
  const { pathname } = useLocation();
  return <p>{`at ${pathname}`}</p>;
}

function show(planId: string, routes: Record<string, Handler> = {}) {
  const calls = stubApi({
    [FEATURES]: features(),
    [PLANS]: plans(),
    [RUNNING]: runningPlan('basic'),
    'GET /api/v1/credits/balance': {
      status: 200,
      body: { balance: 40000, granted: 140000, planBalance: 30000 },
    },
    ...routes,
  });
  renderRoute(
    '/billing/plans/upgrade/:planId',
    `/billing/plans/upgrade/${planId}`,
    <UpgradePlanPage />,
    <>
      <Route path="/billing/plans" element={<Where />} />
      <Route path="/billing/topups/:orderId" element={<Where />} />
    </>,
  );
  return calls;
}

describe('UpgradePlanPage', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    vi.unstubAllGlobals();
    setToken(null);
  });

  it('shows the price and the carried credits, and opens an order only on the pay button', async () => {
    const calls = show('advanced', {
      'POST /api/v1/billing/plan-orders': { status: 200, body: order({ id: 'o7' }) },
    });

    const pay = await screen.findByRole('button', { name: 'Pay 1,099,000 ₫' });
    expect(await screen.findByText('+30,000')).toBeInTheDocument();
    expect(screen.getByText('380,000')).toBeInTheDocument();
    expect(calls.some((call) => call.method === 'POST')).toBe(false);

    await userEvent.setup().click(pay);
    expect(await screen.findByText('at /billing/topups/o7')).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({ planId: 'advanced' });
  });

  it.each([
    ['a member on Free', 'advanced', runningPlan()],
    ['the plan already running', 'basic', runningPlan('basic')],
    ['a lower plan', 'basic', runningPlan('advanced')],
    ['an unknown plan', 'gold', runningPlan('basic')],
  ])('sends %s back to the plans', async (_case, planId, running) => {
    show(planId, { [RUNNING]: running });

    await waitFor(() => expect(screen.getByText('at /billing/plans')).toBeInTheDocument());
  });
});

describe('addVietnamMonth', () => {
  it.each([
    ['2026-12-23T03:00:00Z', '2027-01-23T03:00:00.000Z'],
    ['2027-01-31T03:00:00Z', '2027-02-28T03:00:00.000Z'],
    // Already 1 February in Vietnam.
    ['2027-01-31T18:00:00Z', '2027-02-28T18:00:00.000Z'],
  ])('ends a period started at %s at %s', (start, end) => {
    expect(new Date(addVietnamMonth(Date.parse(start))).toISOString()).toBe(end);
  });
});
