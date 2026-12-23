import { setToken } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute, settled, stubApi, type RecordedCall } from '../../test/fakeApi';
import { CheckoutPage } from './CheckoutPage';
import { CheckoutResultPage } from './CheckoutResultPage';
import { TestGatewayPage } from './TestGatewayPage';

const REF = 'fc_0123456789abcdef0123456789abcdef';
const OPEN = 'POST /api/v1/billing/checkout/topups';
const ORDER = `GET /api/v1/billing/checkout/orders/${REF}`;
const ANSWER = `POST /api/v1/billing/test-gateway/orders/${REF}/answer`;
const PAY_URL = `/billing/test-gateway/${REF}`;

const order = (state: string, more: object = {}) => ({
  transactionId: 'tx-1',
  orderRef: REF,
  packageId: 'p1',
  description: 'Nạp 10.000 credit (Trải Nghiệm)',
  amountVnd: 50000,
  credits: 10000,
  state,
  credited: false,
  testPayment: true,
  payUrl: state === 'WAITING' ? PAY_URL : null,
  openedAt: '2026-12-23T03:00:00Z',
  expiresAt: '2026-12-23T03:15:00Z',
  ...more,
});
const ok = (body: unknown) => ({ status: 200, body });

const ON = {
  'GET /api/v1/features': ok({ credits: true, checkout: true, testPayments: true }),
  'GET /api/v1/credits/balance': ok({ balance: 900, granted: 1000 }),
  'GET /api/v1/billing/topup-packages': ok({
    data: [
      { id: 'p1', name: 'Trải Nghiệm', nameEn: 'Starter', priceVnd: 50000, credits: 10000, sortOrder: 1 },
      { id: 'p2', name: 'Tiết Kiệm', nameEn: null, priceVnd: 150000, credits: 35000, sortOrder: 2 },
    ],
  }),
};

const RESULT = <Route path="/billing/return" element={<CheckoutResultPage />} />;
const GATEWAY = <Route path="/billing/test-gateway/:orderRef" element={<TestGatewayPage />} />;
const renderTopup = () =>
  renderRoute(
    '/billing/topup',
    '/billing/topup',
    <CheckoutPage />,
    <>
      {RESULT}
      {GATEWAY}
    </>,
  );
const renderResult = (search = `?orderId=${REF}`) =>
  renderRoute('/billing/return', { pathname: '/billing/return', search }, <CheckoutResultPage />);

describe('top-up checkout', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('buys a package, pays at the test gateway and lands on the paid result', async () => {
    let state = order('WAITING');
    const calls = stubApi({
      ...ON,
      [OPEN]: ok(order('WAITING')),
      [ORDER]: () => ok(state),
      [ANSWER]: () => {
        state = order('PAID', { credited: true });
        return ok(state);
      },
    });
    renderTopup();

    await userEvent.click(await screen.findByRole('button', { name: 'Buy Starter' }));
    expect(await screen.findByRole('heading', { name: 'Test payment gateway' })).toBeInTheDocument();
    expect(screen.getByRole('note')).toHaveTextContent('Test payment, no real money.');
    expect(await screen.findByText('50,000 ₫')).toBeInTheDocument();
    await userEvent.click(await screen.findByRole('button', { name: 'Pay' }));

    expect(await screen.findByRole('heading', { name: 'Top-up complete' })).toBeInTheDocument();
    expect(calls.find((call) => call.path.endsWith('/topups'))?.body).toEqual({
      packageId: 'p1',
      idempotencyKey: expect.stringMatching(/^[0-9a-f-]{36}$/) as string,
    });
    expect(calls.find((call) => call.path.endsWith('/answer'))?.body).toEqual({ choice: 'PAY' });
  });

  const keysOf = (calls: RecordedCall[]) =>
    calls
      .filter((call) => call.path.endsWith('/topups'))
      .map((call) => (call.body as { idempotencyKey: string }).idempotencyKey);

  it('shows what the server said when it refuses, and tries again with a new key', async () => {
    let tries = 0;
    const calls = stubApi({
      ...ON,
      [OPEN]: () =>
        tries++ === 0
          ? { status: 503, body: { status: 503, detail: 'The gateway does not answer.' } }
          : ok(order('WAITING')),
      [ORDER]: ok(order('WAITING')),
    });
    renderTopup();

    const buy = await screen.findByRole('button', { name: 'Buy Starter' });
    await userEvent.click(buy);
    expect(await screen.findByRole('alert')).toHaveTextContent('The gateway does not answer.');
    await userEvent.click(buy);

    expect(await screen.findByRole('heading', { name: 'Test payment gateway' })).toBeInTheDocument();
    const keys = keysOf(calls);
    expect(keys).toHaveLength(2);
    expect(keys[0]).not.toBe(keys[1]);
  });

  it('keeps the key when no answer came back, because the order may be open', async () => {
    let tries = 0;
    const calls = stubApi({
      ...ON,
      [OPEN]: () => {
        if (tries++ === 0) throw new TypeError('Failed to fetch');
        return ok(order('WAITING'));
      },
      [ORDER]: ok(order('WAITING')),
    });
    renderTopup();

    const buy = await screen.findByRole('button', { name: 'Buy Starter' });
    await userEvent.click(buy);
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    await userEvent.click(buy);

    expect(await screen.findByRole('heading', { name: 'Test payment gateway' })).toBeInTheDocument();
    const keys = keysOf(calls);
    expect(keys).toHaveLength(2);
    expect(keys[0]).toBe(keys[1]);
  });

  it('opens one order when the button is pressed twice', async () => {
    const calls = stubApi({
      ...ON,
      [OPEN]: ok(order('WAITING')),
      [ORDER]: ok(order('WAITING')),
    });
    renderTopup();

    await userEvent.dblClick(await screen.findByRole('button', { name: 'Buy Starter' }));

    expect(await screen.findByRole('heading', { name: 'Test payment gateway' })).toBeInTheDocument();
    expect(new Set(keysOf(calls)).size).toBe(1);
  });

  it.each([
    ['../../me', '/billing/return?orderId=..%2F..%2Fme'],
    ['a longer value', `/billing/return?orderId=${REF}%2Fanswer`],
  ])('asks the server nothing for an order id of another shape: %s', async (_name, url) => {
    const calls = stubApi({});
    const [pathname = '', search = ''] = url.split('?');
    renderRoute('/billing/return', { pathname, search: `?${search}` }, <CheckoutResultPage />);

    expect(await screen.findByText('This order was not found.')).toBeInTheDocument();
    expect(calls.filter((call) => call.path.includes('/checkout/'))).toHaveLength(0);
  });

  it('does not send a malformed order id from the payment page either', async () => {
    const calls = stubApi({});
    renderRoute(
      '/billing/test-gateway/:orderRef',
      '/billing/test-gateway/fc_nope',
      <TestGatewayPage />,
    );

    expect(await screen.findByText('This order was not found.')).toBeInTheDocument();
    expect(calls.filter((call) => call.path.includes('/checkout/'))).toHaveLength(0);
  });

  it('says top-up is off, offers no package and asks for none', async () => {
    const calls = stubApi({ 'GET /api/v1/features': ok({ credits: true, checkout: false }) });
    const { queryClient } = renderTopup();

    expect(await screen.findByText('Top-up is turned off.')).toBeInTheDocument();
    await settled(queryClient);
    expect(screen.queryByRole('link', { name: 'Top up credits' })).not.toBeInTheDocument();
    expect(calls.some((call) => call.path.endsWith('/topup-packages'))).toBe(false);
  });

  it('shows an error with a retry when the packages cannot be read, and an empty catalogue', async () => {
    let reply: { status: number; body: unknown } = { status: 500, body: {} };
    stubApi({ ...ON, 'GET /api/v1/billing/topup-packages': () => reply });
    renderTopup();

    expect(await screen.findByText('Could not load the credit packages.')).toBeInTheDocument();
    reply = ok({ data: [] });
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }));
    expect(
      await screen.findByText('No credit packages are on sale right now.'),
    ).toBeInTheDocument();
  });

  it.each([
    ['WAITING', {}, 'Waiting for the payment', 'Open the payment page'],
    ['PAID', {}, 'Paid, adding your credits', 'View the credit ledger'],
    ['PAID', { credited: true }, 'Top-up complete', 'View the credit ledger'],
    ['FAILED', {}, 'The payment failed', 'Top up again'],
    ['CANCELLED', {}, 'The payment was cancelled', 'Top up again'],
    ['EXPIRED', {}, 'The order expired', 'Top up again'],
    ['REFUNDED', { credited: true }, 'Refunded', 'View the payment'],
    ['HELD', {}, 'We are checking this payment', 'View the payment'],
  ])('shows a %s order %o as "%s"', async (state, more, title, link) => {
    stubApi({ [ORDER]: ok(order(state, more)) });
    renderResult();

    expect(await screen.findByRole('heading', { name: title })).toBeInTheDocument();
    expect(within(screen.getByRole('navigation')).getByRole('link', { name: link })).toBeVisible();
  });

  it('says of a held order refunded later that no credits were added, not taken back', async () => {
    stubApi({ [ORDER]: ok(order('HELD_REFUNDED')) });
    renderResult();

    expect(await screen.findByRole('heading', { name: 'Refunded' })).toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveTextContent('No credits were added');
    expect(screen.getByRole('status')).not.toHaveTextContent('taken back');
    expect(screen.queryByRole('link', { name: 'Top up again' })).not.toBeInTheDocument();
  });

  it('gives a reason for a held order that is true however it came to be held', async () => {
    stubApi({ [ORDER]: ok(order('HELD')) });
    renderResult();

    expect(await screen.findByRole('status')).toHaveTextContent(
      'This payment needs a check, so its credits are not in your wallet.',
    );
    expect(screen.queryByRole('link', { name: 'Top up again' })).not.toBeInTheDocument();
  });

  it('believes the server, not what the address claims', async () => {
    stubApi({ [ORDER]: ok(order('FAILED')) });
    renderResult(`?orderId=${REF}&resultCode=0&message=Success&amount=1`);

    expect(await screen.findByRole('heading', { name: 'The payment failed' })).toBeInTheDocument();
    expect(screen.queryByText('Top-up complete')).not.toBeInTheDocument();
  });

  it('follows a waiting order until its credit has arrived', async () => {
    const states = [order('WAITING'), order('PAID'), order('PAID', { credited: true })];
    let read = 0;
    stubApi({ [ORDER]: () => ok(states[Math.min(read++, 2)]) });
    renderResult();

    expect(await screen.findByText('Waiting for the payment')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByText('Top-up complete')).toBeInTheDocument(), {
      timeout: 8_000,
    });
    expect(read).toBe(3);
  }, 12_000);

  it.each(['', `?orderId=${REF}`])('says an order is not found for "%s"', async (search) => {
    stubApi({});
    renderResult(search);

    expect(await screen.findByText('This order was not found.')).toBeInTheDocument();
  });

  it('sends an answer that came too late to the result page', async () => {
    let state = order('WAITING');
    stubApi({
      [ORDER]: () => ok(state),
      [ANSWER]: () => {
        state = order('EXPIRED');
        return { status: 409, body: { status: 409, code: 'checkout_order_closed' } };
      },
    });
    renderRoute('/billing/test-gateway/:orderRef', PAY_URL, <TestGatewayPage />, RESULT);

    await userEvent.click(await screen.findByRole('button', { name: 'Cancel the payment' }));

    expect(await screen.findByRole('heading', { name: 'The order expired' })).toBeInTheDocument();
  });
});
