import { setToken } from '@flow-cortex/api-client';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { ReactElement } from 'react';
import { Route } from 'react-router-dom';
import { renderRoute, settled, stubApi, type Handler } from '../../test/fakeApi';
import { RUNNING, runningPlan } from '../../test/planFixtures';
import { FEATURES, features, order } from '../../test/topupFixtures';
import { TopupPaymentPage } from './TopupPaymentPage';

const GET = 'GET /api/v1/billing/topups/o1';
const CREDIT = 'GET /api/v1/credits/topups/o1';

const planOrder = (outcome: string, endsAt: string | null, status = 'succeeded') => ({
  status: 200,
  body: order({
    kind: 'plan_purchase',
    packageId: null,
    description: 'Gói Nâng cao (1 tháng)',
    amount: 1099000,
    credits: 350000,
    status,
    plan: { planId: 'advanced', name: 'Nâng cao', nameEn: 'Advanced', outcome, endsAt },
  }),
});

const credit = {
  status: 200,
  body: { credited: true, amount: 350000, balance: 390000, carriedOver: 30000 },
};

function show(routes: Record<string, Handler>, extra?: ReactElement) {
  const calls = stubApi({ [FEATURES]: features(), [CREDIT]: credit, ...routes });
  const result = renderRoute(
    '/billing/topups/:orderId',
    '/billing/topups/o1',
    <TopupPaymentPage />,
    extra,
  );
  return { calls, ...result };
}

describe('the payment screen of a plan order', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    vi.unstubAllGlobals();
    setToken(null);
  });

  it('names the plan and goes back to the plans while waiting for the money', async () => {
    show({ [GET]: planOrder('waiting', null, 'pending') });

    expect(await screen.findByText('Advanced plan, 1 month: 350,000 credits')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to packages' })).toHaveAttribute(
      'href',
      '/billing/plans',
    );
  });

  it('says the money is being processed until the credits are in the wallet', async () => {
    show({
      [GET]: planOrder('waiting', null),
      [CREDIT]: { status: 200, body: { credited: false } },
    });

    expect(
      await screen.findByRole('heading', { name: 'Received 1,099,000 ₫ (test)' }),
    ).toBeInTheDocument();
    expect(screen.getAllByText('Money received and being processed.').length).toBeGreaterThan(0);
    expect(screen.queryByText(/is active/)).not.toBeInTheDocument();
  });

  it('shows the period, the credits added, the carried ones and the balance', async () => {
    show({ [GET]: planOrder('active', '2027-01-23T03:00:00Z') });

    expect(
      await screen.findByText('The Advanced plan is active. This period runs until Jan 23, 2027.'),
    ).toBeInTheDocument();
    expect(screen.getByText('350,000 credits added.')).toBeInTheDocument();
    expect(
      screen.getByText('30,000 unused credits of the old plan carried over.'),
    ).toBeInTheDocument();
    expect(screen.getByText('New balance: 390,000 credits')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'View my plan' })).toHaveAttribute(
      'href',
      '/billing/plans',
    );
  });

  it('says when the paid period has already ended', async () => {
    show({ [GET]: planOrder('active', '2026-12-01T03:00:00Z') });

    expect(await screen.findByText('This period ended on Dec 1, 2026.')).toBeInTheDocument();
    expect(screen.queryByText(/is active/)).not.toBeInTheDocument();
  });

  it('leads a member on a plan to the upgrade confirmation for a new order', async () => {
    const { calls, queryClient } = show(
      { [GET]: planOrder('waiting', null, 'expired'), [RUNNING]: runningPlan('basic') },
      <Route path="/billing/plans/upgrade/:planId" element={<p>the confirmation</p>} />,
    );

    const again = await screen.findByRole('button', { name: 'Create a new order' });
    await settled(queryClient);
    await userEvent.click(again);

    expect(await screen.findByText('the confirmation')).toBeInTheDocument();
    expect(calls.some((call) => call.method === 'POST')).toBe(false);
  });

  it('opens a new plan order at once for a member on Free', async () => {
    const { calls, queryClient } = show({
      [GET]: planOrder('waiting', null, 'expired'),
      [RUNNING]: runningPlan(),
    });

    const again = await screen.findByRole('button', { name: 'Create a new order' });
    await settled(queryClient);
    await userEvent.click(again);

    await waitFor(() =>
      expect(calls.find((call) => call.method === 'POST')?.body).toEqual({ planId: 'advanced' }),
    );
  });

  it('says a held payment waits for review and asks for no credits', async () => {
    const { calls, queryClient } = show({ [GET]: planOrder('held', null) });

    await screen.findByText(
      'The money arrived. It is waiting for review; no plan or credits changed.',
    );
    await settled(queryClient);
    await waitFor(() => expect(screen.queryByText(/credits added\./)).not.toBeInTheDocument());
    expect(calls.some((call) => call.path === '/api/v1/credits/topups/o1')).toBe(false);
  });
});
