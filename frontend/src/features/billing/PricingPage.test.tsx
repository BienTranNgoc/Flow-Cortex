import { setToken } from '@flow-cortex/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute, settled, stubApi } from '../../test/fakeApi';
import { PLANS, sale } from '../../test/planFixtures';
import { PricingPage } from './PricingPage';

const REF = 'fc_0123456789abcdef0123456789abcdef';
const ok = (body: unknown) => ({ status: 200, body });

const plan = (id: string, more: object = {}) => ({
  id,
  name: id,
  nameEn: null,
  taglineVi: null,
  taglineEn: null,
  marketingFeatures: { vi: [], en: [] },
  isPopular: false,
  cycles: [],
  ...more,
});
const cycle = (billingCycle: string, priceVnd: number, includedCreditsPerMonth: number) => ({
  billingCycle,
  priceVnd,
  includedCreditsPerMonth,
  sale: null,
});

const ROUTES = {
  'GET /api/v1/features': ok({ credits: true, checkout: true, testPayments: true }),
  'GET /api/v1/billing/topup-packages': ok({
    data: [{ id: 'p1', name: 'Starter', nameEn: null, priceVnd: 50000, credits: 10000, sortOrder: 1 }],
  }),
  [PLANS]: ok({
    data: [
      plan('Free', { cycles: [cycle('monthly', 0, 0)] }),
      plan('Pro', {
        cycles: [cycle('monthly', 849000, 45000), cycle('yearly', 8490000, 45000)],
        marketingFeatures: { vi: ['Mọi quy trình'], en: ['Every workflow'] },
      }),
      plan('Team'),
    ],
  }),
};

const renderPricing = () =>
  renderRoute(
    '/pricing',
    '/pricing',
    <PricingPage />,
    <>
      <Route path="/billing/test-gateway/:orderRef" element={<p>payment page</p>} />
      <Route path="/billing/plans" element={<p>plans page</p>} />
    </>,
  );
const card = async (name: string) =>
  within((await screen.findByRole('heading', { name })).closest('li') as HTMLElement);

describe('PricingPage', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('shows the month and year prices that exist and opens no plan for sale', async () => {
    stubApi(ROUTES);
    renderPricing();

    const pro = await card('Pro');
    expect(pro.getByText('849,000 ₫ / month')).toBeInTheDocument();
    expect(pro.getByText('8,490,000 ₫ / year')).toBeInTheDocument();
    expect(pro.getByText('Every workflow')).toBeInTheDocument();
    expect(pro.getByRole('button', { name: 'Pro: not open yet' })).toBeDisabled();
    const free = await card('Free');
    expect(free.getByText('Free', { selector: 'p' })).toBeInTheDocument();
    expect(free.queryByText(/year/)).not.toBeInTheDocument();
    expect((await card('Team')).getByText('No price yet.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Buy (Free|Pro|Team)/ })).not.toBeInTheDocument();
  });

  it('takes a credit package to the existing checkout', async () => {
    const calls = stubApi({
      ...ROUTES,
      'POST /api/v1/billing/checkout/topups': ok({
        orderRef: REF,
        state: 'WAITING',
        payUrl: `/billing/test-gateway/${REF}`,
      }),
    });
    renderPricing();

    await userEvent.click(await screen.findByRole('button', { name: 'Buy Starter' }));

    expect(await screen.findByText('payment page')).toBeInTheDocument();
    expect(calls.find((call) => call.path.endsWith('/topups'))?.body).toMatchObject({
      packageId: 'p1',
    });
  });

  it('gives way to the plans page while VietQR is on, even with checkout on', async () => {
    stubApi({
      ...ROUTES,
      'GET /api/v1/features': ok({ credits: true, checkout: true, simulatedTopups: true }),
    });
    renderPricing();

    expect(await screen.findByText('plans page')).toBeInTheDocument();
  });

  it('shows the running sale price with the regular one', async () => {
    const onSale = { ...cycle('monthly', 849000, 45000), sale: sale(449000, 47) };
    stubApi({ ...ROUTES, [PLANS]: ok({ data: [plan('Pro', { cycles: [onSale] })] }) });
    renderPricing();

    const pro = await card('Pro');
    expect(pro.getByText('449,000 ₫ / month')).toBeInTheDocument();
    expect(pro.getByText('Regular price 849,000 ₫')).toBeInTheDocument();
  });

  it.each([
    ['checkout is off', ok({ credits: true, checkout: false })],
    ['the switches cannot be read', { status: 500, body: {} }],
  ])('offers no package to buy when %s', async (_name, features) => {
    stubApi({ ...ROUTES, 'GET /api/v1/features': features });
    renderPricing();

    expect(await screen.findByRole('button', { name: 'Starter: not open yet' })).toBeDisabled();
    expect(screen.queryByRole('button', { name: /^Buy/ })).not.toBeInTheDocument();
  });

  it('retries plans that could not be read, and says when there are none', async () => {
    let reply: { status: number; body: unknown } = { status: 500, body: {} };
    stubApi({ ...ROUTES, [PLANS]: () => reply });
    const { queryClient } = renderPricing();

    expect(await screen.findByText('Could not load the subscription plans.')).toBeInTheDocument();
    await settled(queryClient);
    reply = ok({ data: [] });
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }));
    expect(
      await screen.findByText('There are no subscription plans right now.'),
    ).toBeInTheDocument();
  });
});
