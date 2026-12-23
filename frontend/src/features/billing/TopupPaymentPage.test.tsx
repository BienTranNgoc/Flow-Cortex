import { setToken } from '@flow-cortex/api-client';
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, useLocation } from 'react-router-dom';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { FEATURES, PACKAGES, features, order, packages } from '../../test/topupFixtures';
import { TopupPaymentPage } from './TopupPaymentPage';

const GET = 'GET /api/v1/billing/topups/o1';
const SIMULATE = 'POST /api/v1/billing/topups/o1/simulated-notices';
const CREDIT = 'GET /api/v1/credits/topups/o1';
const OPEN = 'POST /api/v1/billing/topups';

const ok = (body: unknown) => ({ status: 200, body });
const paid = (overrides: Record<string, unknown> = {}) =>
  order({ status: 'succeeded', paidAt: '2026-12-23T10:01:00Z', hasNotice: true, ...overrides });

function Where() {
  const { pathname, search } = useLocation();
  return <p>{`at ${pathname}${search}`}</p>;
}

function show(routes: Record<string, Handler> = {}, search = '') {
  const calls = stubApi({
    [FEATURES]: features(),
    [PACKAGES]: packages(),
    [GET]: ok(order()),
    ...routes,
  });
  const result = renderRoute(
    '/billing/topups/:orderId',
    `/billing/topups/o1${search}`,
    <TopupPaymentPage />,
    <Route path="/billing/topups" element={<Where />} />,
  );
  return { calls, ...result };
}

const send = async (label: string) => {
  const user = userEvent.setup();
  await user.click(await screen.findByRole('radio', { name: new RegExp(`^${label}`) }));
  await user.click(screen.getByRole('button', { name: 'Simulate money received' }));
};

describe('TopupPaymentPage', () => {
  let restoreDialog: () => void;

  beforeEach(() => {
    setToken('t', true);
    restoreDialog = stubModalDialog();
  });

  afterEach(() => {
    restoreDialog();
    vi.useRealTimers();
    vi.unstubAllGlobals();
    setToken(null);
  });

  it('shows the code, the test mark, copyable details and the countdown', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    const user = userEvent.setup();
    vi.stubGlobal('navigator', { ...navigator, clipboard: { writeText } });
    show();

    expect(await screen.findByRole('img', { name: /Test VietQR code/ })).toHaveAttribute(
      'src',
      order().qrDataUrl,
    );
    expect(screen.getByText('TEST – DO NOT TRANSFER MONEY')).toBeInTheDocument();
    expect(screen.getByRole('timer')).toHaveTextContent('15:00');
    expect(screen.getByRole('timer')).toHaveAttribute('aria-live', 'off');
    for (const value of ['Ngân hàng thử nghiệm (999999)', '0000000000', '300,000 ₫', 'FCABCDEFGHJK']) {
      expect(screen.getAllByText(value).length).toBeGreaterThan(0);
    }

    await user.click(screen.getByRole('button', { name: 'Copy amount' }));
    expect(writeText).toHaveBeenCalledWith('300000');
    expect(await screen.findByText('Copied amount.')).toBeInTheDocument();
  });

  it('keeps the details when the code cannot be shown', async () => {
    show();
    fireEvent.error(await screen.findByRole('img', { name: /Test VietQR code/ }));

    expect(screen.getByText(/The QR code could not be drawn/)).toBeInTheDocument();
    expect(screen.getByText('TEST – DO NOT TRANSFER MONEY')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Reload code' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Copy transfer content' })).toBeInTheDocument();
  });

  it('says the order expires when its time runs out, whatever its lifetime is', async () => {
    show();

    expect(
      await screen.findByText(
        'Your order is kept if you leave, and expires by itself when the time runs out.',
      ),
    ).toBeInTheDocument();
  });

  it.each([{ simulatedTopups: false }, { credits: false }])(
    'shows only the switched-off state when top-ups are not available (%o)',
    async (off) => {
      show({ [FEATURES]: features(off) });

      expect(await screen.findByText(/Payment is not open/)).toBeInTheDocument();
      expect(screen.queryByRole('timer')).not.toBeInTheDocument();
      expect(screen.queryByRole('button', { name: 'Simulate money received' })).not.toBeInTheDocument();
    },
  );

  it('does not call payment switched off while the features are still loading', async () => {
    show({ [FEATURES]: () => new Promise<never>(() => {}) });

    expect(await screen.findByRole('timer')).toBeInTheDocument();
    expect(screen.queryByText(/Payment is not open/)).not.toBeInTheDocument();
  });

  const fakeClock = () =>
    vi.useFakeTimers({
      shouldAdvanceTime: true,
      toFake: ['setTimeout', 'setInterval', 'clearTimeout', 'clearInterval', 'Date', 'performance'],
    });

  it('keeps asking about an expired order while its notice is still being processed', async () => {
    fakeClock();
    let current = order({ status: 'expired' });
    show({
      [GET]: () => ok(current),
      [SIMULATE]: ok({ ...current, outcome: 'pending' }),
      [CREDIT]: ok({ credited: true, amount: 50000, balance: 50040 }),
    });
    await send('Exact amount');
    await screen.findAllByText('Sent. The notice is still being processed.');

    await act(() => vi.advanceTimersByTimeAsync(3_100));
    current = paid({ late: true });
    await act(() => vi.advanceTimersByTimeAsync(3_100));

    expect(await screen.findByText('50,000 credits added.')).toBeInTheDocument();
  });

  it('stops asking about an expired order after a minute without a change', async () => {
    fakeClock();
    const expired = order({ status: 'expired' });
    const { calls } = show({
      [GET]: ok(expired),
      [SIMULATE]: ok({ ...expired, outcome: 'pending' }),
    });
    const reads = () => calls.filter((call) => call.path.endsWith('/topups/o1')).length;
    await send('Exact amount');
    await screen.findAllByText('Sent. The notice is still being processed.');
    const before = reads();

    await act(() => vi.advanceTimersByTimeAsync(30_000));
    expect(reads()).toBeGreaterThanOrEqual(before + 8);

    await act(() => vi.advanceTimersByTimeAsync(35_000));
    const after = reads();
    await act(() => vi.advanceTimersByTimeAsync(30_000));
    expect(reads()).toBe(after);
  });

  it('counts down from the server times and expires at zero, announcing only the thresholds', async () => {
    vi.useFakeTimers({
      shouldAdvanceTime: true,
      toFake: ['setTimeout', 'setInterval', 'clearTimeout', 'clearInterval', 'Date', 'performance'],
    });
    // A device clock a year off changes nothing.
    vi.setSystemTime(new Date('2027-12-23T00:00:00Z'));
    // The server's clock moves on with each poll.
    const start = performance.now();
    show({
      [GET]: () =>
        ok(
          order({
            serverTime: new Date(
              Date.parse('2026-12-23T10:00:00Z') + performance.now() - start,
            ).toISOString(),
            expiresAt: '2026-12-23T10:05:05Z',
          }),
        ),
    });
    expect(await screen.findByRole('timer')).toHaveTextContent(/05:0[45]/);
    expect(screen.queryByText(/minutes left on this order/)).not.toBeInTheDocument();

    await act(() => vi.advanceTimersByTimeAsync(8_000));
    expect(await screen.findByText('5 minutes left on this order.')).toBeInTheDocument();

    await act(() => vi.advanceTimersByTimeAsync(240_000));
    expect(await screen.findByText('1 minute left on this order.')).toBeInTheDocument();

    await act(() => vi.advanceTimersByTimeAsync(60_000));
    expect(await screen.findByRole('heading', { name: 'This order has expired.' })).toBeInTheDocument();
    expect(screen.queryByRole('timer')).not.toBeInTheDocument();
  });

  it('keeps the last state and keeps trying when the connection is lost', async () => {
    vi.useFakeTimers({
      shouldAdvanceTime: true,
      toFake: ['setTimeout', 'setInterval', 'clearTimeout', 'clearInterval', 'Date', 'performance'],
    });
    let reply = ok(order()) as { status: number; body: unknown };
    show({ [GET]: () => reply });
    expect(await screen.findByRole('timer')).toBeInTheDocument();

    reply = { status: 500, body: { status: 500 } };
    await act(() => vi.advanceTimersByTimeAsync(3_100));
    expect((await screen.findAllByText(/Connection lost, retrying/)).length).toBeGreaterThan(0);
    expect(screen.getByRole('timer')).toBeInTheDocument();

    reply = ok(order()) as typeof reply;
    await act(() => vi.advanceTimersByTimeAsync(3_100));
    expect(await screen.findByText('Connected again.')).toBeInTheDocument();
  });

  it.each([
    [{ receivedVnd: 295000, expectedVnd: 300000 }, 'The amount received is too low. No credits were added.', 'Short', '5,000 ₫'],
    [{ receivedVnd: 310000, expectedVnd: 300000 }, 'The amount received is too high. No credits were added.', 'Over', '10,000 ₫'],
  ])('shows a wrong amount %o with its difference', async (mismatch, text, term, difference) => {
    show({ [GET]: ok(order({ mismatch, hasNotice: true })) });

    const notice = (await screen.findByText(text)).parentElement!;
    expect(within(notice).getByText(term).nextElementSibling).toHaveTextContent(difference);
  });

  it('offers a new order for the same package once expired, keeping the return path', async () => {
    const { calls } = show(
      {
        [GET]: ok(order({ status: 'expired' })),
        [OPEN]: ok(order({ id: 'o2' })),
        'GET /api/v1/billing/topups/o2': ok(order({ id: 'o2', transferCode: 'FCNEW' })),
      },
      '?returnTo=%2Fworkflows%2Fw1',
    );
    await userEvent
      .setup()
      .click(await screen.findByRole('button', { name: 'Create a new order' }));

    expect(await screen.findByText('FCNEW')).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({ packageId: 'p2' });
    expect(screen.getByRole('link', { name: 'Back to packages' })).toHaveAttribute(
      'href',
      '/billing/topups?returnTo=%2Fworkflows%2Fw1',
    );
  });

  it('says when the order is not found', async () => {
    show({ [GET]: { status: 404, body: { status: 404 } } });

    expect(await screen.findByText('We could not find this payment.')).toBeInTheDocument();
  });

  it('says when payment is switched off', async () => {
    show({ [GET]: { status: 503, body: { status: 503 } } });

    expect(await screen.findByText(/Payment is not open/)).toBeInTheDocument();
  });

  it('offers a retry when the first read fails', async () => {
    show({ [GET]: { status: 500, body: { status: 500 } } });

    expect(await screen.findByRole('button', { name: 'Retry' })).toBeInTheDocument();
  });

  it.each([
    ['amount_mismatch', 'Too little', 'short', { mismatch: { receivedVnd: 295000, expectedVnd: 300000 } }, 'Sent 295,000 ₫. The order is still unpaid.'],
    ['not_matched', 'Wrong content', 'wrong_content', {}, 'Sent. The content matches no order, so this order is still unpaid and no credits were added.'],
    ['not_matched', 'Wrong content', 'wrong_content', { status: 'expired' }, 'Sent. The content matches no order, so this order stays expired and no credits were added.'],
    ['already_processed', 'Send the same notice again', 'resend_last', { hasNotice: true }, 'This notice was already recorded. Nothing changed.'],
    ['already_paid', 'Exact amount', 'exact', {}, 'This order was already paid. No credits were added.'],
    ['pending', 'Too much', 'over', {}, 'Sent. The notice is still being processed.'],
  ])('reports the outcome %s', async (outcome, option, kind, fields, message) => {
    const { calls } = show({
      [GET]: ok(order(fields)),
      [SIMULATE]: ok({ ...order(fields), outcome }),
    });
    await send(option);

    expect((await screen.findAllByText(message)).length).toBeGreaterThan(0);
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({ kind });
  });

  it('cannot resend before a notice exists', async () => {
    show();
    expect(await screen.findByRole('radio', { name: /^Send the same notice again/ })).toBeDisabled();
  });

  it('says so when the server has no notice to send again', async () => {
    show({
      [GET]: ok(order({ hasNotice: true })),
      [SIMULATE]: { status: 409, body: { status: 409, code: 'no_notice_to_resend' } },
    });
    await send('Send the same notice again');

    expect((await screen.findAllByText('No notice to send again yet')).length).toBeGreaterThan(0);
  });

  it('moves to the paid result once the exact notice pays the order', async () => {
    let current = order();
    show({
      [GET]: () => ok(current),
      [SIMULATE]: () => {
        current = paid();
        return ok({ ...current, outcome: 'paid' });
      },
      [CREDIT]: ok({ credited: true, amount: 50000, balance: 50040 }),
    });
    await send('Exact amount');

    expect(await screen.findByText('50,000 credits added.')).toBeInTheDocument();
    expect(screen.queryByRole('timer')).not.toBeInTheDocument();
    expect(screen.getAllByRole('radio')).toHaveLength(1);
  });

  it('keeps the order and lets the member press again when the request fails', async () => {
    const { calls } = show({ [SIMULATE]: { status: 500, body: { status: 500 } } });
    await send('Exact amount');

    expect(
      (await screen.findAllByText('The simulated notice was not sent. The order has not changed. Try again.'))
        .length,
    ).toBeGreaterThan(0);
    expect(screen.getByRole('timer')).toBeInTheDocument();
    await userEvent.setup().click(screen.getByRole('button', { name: 'Simulate money received' }));
    await waitFor(() => expect(calls.filter((call) => call.method === 'POST')).toHaveLength(2));
  });

  it('says credits are being added until they are in the wallet, then shows the new balance', async () => {
    vi.useFakeTimers({
      shouldAdvanceTime: true,
      toFake: ['setTimeout', 'setInterval', 'clearTimeout', 'clearInterval', 'Date', 'performance'],
    });
    let credit: Record<string, unknown> = { credited: false, amount: null, balance: 40 };
    const { queryClient } = show(
      { [GET]: ok(paid()), [CREDIT]: () => ok(credit) },
      '?returnTo=%2Fworkflows%2Fw1',
    );
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries');
    expect((await screen.findAllByText('Money received. Credits are being added…')).length).toBeGreaterThan(0);
    expect(screen.queryByText('50,000 credits added.')).not.toBeInTheDocument();
    expect(invalidate).not.toHaveBeenCalled();

    credit = { credited: true, amount: 50000, balance: 50040 };
    await act(() => vi.advanceTimersByTimeAsync(2_100));
    expect(await screen.findByText('50,000 credits added.')).toBeInTheDocument();
    expect(screen.getByText('New balance: 50,040 credits')).toBeInTheDocument();
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['credits', 'balance'], exact: true });
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['billing', 'transactions'] });
    expect(screen.getByRole('link', { name: 'Back to the workflow' })).toHaveAttribute(
      'href',
      '/workflows/w1',
    );
    expect(screen.getByRole('link', { name: 'View transaction' })).toHaveAttribute(
      'href',
      '/billing/transactions/o1',
    );
  });

  it('marks a late payment, offers another top-up and only the resend option', async () => {
    show({
      [GET]: ok(paid({ late: true })),
      [CREDIT]: ok({ credited: true, amount: 50000, balance: 50000 }),
    });

    expect(await screen.findByText('Paid late: the money was reported after the order expired.')).toBeInTheDocument();
    expect(screen.getByText('Paid (late)')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Top up again' })).toHaveAttribute('href', '/billing/topups');
    expect(screen.getAllByRole('radio')).toHaveLength(1);
    expect(screen.getByRole('radio', { name: /^Send the same notice again/ })).toBeChecked();
    expect(screen.queryByRole('link', { name: 'Back to the workflow' })).not.toBeInTheDocument();
  });
});
