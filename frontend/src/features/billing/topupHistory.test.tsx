import { setToken } from '@flow-cortex/api-client';
import { screen, within } from '@testing-library/react';
import { renderRoute, settled, stubApi } from '../../test/fakeApi';
import { PLANS, plans } from '../../test/planFixtures';
import { FEATURES, features } from '../../test/topupFixtures';
import { PaymentHistoryPage } from './PaymentHistoryPage';
import { TransactionDetailPage } from './TransactionDetailPage';

const row = (overrides: Record<string, unknown>) => ({
  id: 'o1',
  kind: 'topup',
  description: 'Nạp 50.000 Điểm',
  amountVnd: 300000,
  status: 'succeeded',
  openedAt: '2026-12-23T10:00:00Z',
  succeededAt: '2026-12-23T10:01:00Z',
  credits: 50000,
  simulated: true,
  expiresAt: '2026-12-23T10:15:00Z',
  late: false,
  planStartsAt: null,
  ...overrides,
});

const detail = (overrides: Record<string, unknown> = {}) => ({
  ...row({}),
  orderRef: 'FCORD_1',
  provider: 'vietqr',
  instrument: null,
  providerPayType: null,
  providerTransactionId: 'SIM-1',
  outcomeCode: null,
  timeline: [],
  ...overrides,
});

const ELIGIBILITY = 'GET /api/v1/billing/transactions/o1/refund-eligibility';

function showDetail(overrides: Record<string, unknown> = {}, switches = features()) {
  const calls = stubApi({
    [FEATURES]: switches,
    'GET /api/v1/billing/transactions/o1': { status: 200, body: detail(overrides) },
  });
  const result = renderRoute(
    '/billing/transactions/:transactionId',
    '/billing/transactions/o1',
    <TransactionDetailPage />,
  );
  return { calls, ...result };
}

describe('top-ups in the payment history', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    vi.unstubAllGlobals();
    setToken(null);
  });

  it('shows credits, the test label, late and expired states in the list', async () => {
    stubApi({
      [FEATURES]: features(),
      'GET /api/v1/billing/transactions': {
        status: 200,
        body: {
          data: [
            row({ id: 'late', late: true }),
            row({ id: 'gone', status: 'expired', succeededAt: null }),
            row({ id: 'momo', simulated: false, credits: null, description: 'Gói Basic' }),
          ],
          meta: { page: 0, size: 20, total: 3 },
        },
      },
    });
    renderRoute('/billing/transactions', '/billing/transactions', <PaymentHistoryPage />);

    const [, late, expired, momo] = await screen.findAllByRole('row');
    expect(within(late!).getByRole('link', { name: 'Top up 50,000 credits' })).toBeInTheDocument();
    expect(within(late!).getByText('+50,000 credits')).toBeInTheDocument();
    expect(within(late!).getByText('Paid (late)')).toBeInTheDocument();
    expect(within(late!).getByText('Test')).toBeInTheDocument();
    expect(within(expired!).getByText('Expired')).toBeInTheDocument();
    expect(within(expired!).queryByText('+50,000 credits')).not.toBeInTheDocument();
    expect(within(momo!).getByRole('link', { name: 'Gói Basic' })).toBeInTheDocument();
    expect(within(momo!).queryByText('Test')).not.toBeInTheDocument();
  });

  it('says from which day a booked plan adds its credits in the list', async () => {
    stubApi({
      [FEATURES]: features(),
      [PLANS]: plans(),
      'GET /api/v1/billing/transactions': {
        status: 200,
        body: {
          data: [
            row({
              kind: 'plan_purchase',
              planId: 'basic',
              description: 'Gói Cơ bản (1 tháng, kỳ tiếp theo)',
              credits: 140000,
              planStartsAt: '2027-01-23T03:00:00Z',
            }),
          ],
          meta: { page: 0, size: 20, total: 1 },
        },
      },
    });
    renderRoute('/billing/transactions', '/billing/transactions', <PaymentHistoryPage />);

    expect(await screen.findByText('+140,000 credits from Jan 23, 2027')).toBeInTheDocument();
    expect(screen.queryByText('+140,000 credits')).not.toBeInTheDocument();
  });

  it('shows credits and the test label on a paid test order, with no refund section', async () => {
    const { calls, queryClient } = showDetail();

    expect(await screen.findByText('+50,000 credits')).toBeInTheDocument();
    expect(screen.getByText('VietQR (test)')).toBeInTheDocument();
    expect(screen.getAllByText('Test').length).toBeGreaterThan(0);
    await settled(queryClient);
    expect(calls.map((call) => `${call.method} ${call.path}`)).not.toContain(ELIGIBILITY);
    expect(screen.queryByRole('link', { name: 'Continue payment' })).not.toBeInTheDocument();
  });

  it('names the plan of a held payment and states no credits', async () => {
    stubApi({
      [FEATURES]: features(),
      [PLANS]: plans(),
      'GET /api/v1/billing/transactions/o1': {
        status: 200,
        body: detail({
          kind: 'plan_purchase',
          planId: 'basic',
          description: 'Gói Cơ bản (1 tháng)',
          credits: null,
          creditStatus: 'held',
        }),
      },
    });
    renderRoute(
      '/billing/transactions/:transactionId',
      '/billing/transactions/o1',
      <TransactionDetailPage />,
    );

    expect(await screen.findByText('Starter plan (1 month)')).toBeInTheDocument();
    expect(screen.getByText('Not added, waiting for a check')).toBeInTheDocument();
    expect(
      screen.getByText('The money arrived. It is waiting for review; no plan or credits changed.'),
    ).toBeInTheDocument();
    expect(screen.queryByText(/^\+/)).not.toBeInTheDocument();
  });

  it('shows the credits of a booked plan as coming, not as added', async () => {
    const calls = stubApi({
      [FEATURES]: features(),
      [PLANS]: plans(),
      'GET /api/v1/billing/transactions/o1': {
        status: 200,
        body: detail({
          kind: 'plan_purchase',
          planId: 'basic',
          description: 'Gói Cơ bản (1 tháng, kỳ tiếp theo)',
          credits: 140000,
          creditStatus: 'scheduled',
          planStartsAt: '2027-01-23T03:00:00Z',
        }),
      },
    });
    const { queryClient } = renderRoute(
      '/billing/transactions/:transactionId',
      '/billing/transactions/o1',
      <TransactionDetailPage />,
    );

    expect(await screen.findByText('Starter plan (1 month, next period)')).toBeInTheDocument();
    expect(screen.getByText('Credits to be added')).toBeInTheDocument();
    expect(screen.queryByText('Credits added')).not.toBeInTheDocument();
    expect(screen.getByText('+140,000 credits from Jan 23, 2027')).toBeInTheDocument();
    await settled(queryClient);
    expect(screen.getByText(/already paid\./)).toHaveTextContent(
      'The Starter plan will start on Jan 23, 2027, already paid. 140,000 credits are added when the new period starts.',
    );
    expect(screen.queryByText('+140,000 credits')).not.toBeInTheDocument();
    expect(calls.map((call) => call.path)).not.toContain('/api/v1/credits/topups/o1');
  });

  it('leads an open test order back to its payment screen', async () => {
    showDetail({ status: 'pending', succeededAt: null });

    expect(await screen.findByRole('link', { name: 'Continue payment' })).toHaveAttribute(
      'href',
      '/billing/topups/o1',
    );
    expect(screen.getByText('Credits added').nextElementSibling).toHaveTextContent('0');
  });

  it('offers no way to the payment screen while top-ups are not available', async () => {
    const { queryClient } = showDetail(
      { status: 'pending', succeededAt: null },
      features({ simulatedTopups: false }),
    );

    await screen.findByText('SIM-1');
    await settled(queryClient);
    expect(screen.queryByRole('link', { name: 'Continue payment' })).not.toBeInTheDocument();
  });

  it('keeps the refund section for another provider and adds no test label', async () => {
    const { calls, queryClient } = showDetail({
      simulated: false,
      provider: 'momo',
      credits: null,
    });

    await screen.findByText('SIM-1');
    await settled(queryClient);
    expect(calls.map((call) => `${call.method} ${call.path}`)).toContain(ELIGIBILITY);
    expect(screen.queryByText('Test')).not.toBeInTheDocument();
    expect(screen.queryByText('Credits added')).not.toBeInTheDocument();
  });
});
