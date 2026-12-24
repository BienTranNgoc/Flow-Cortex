import { setToken } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, useLocation } from 'react-router-dom';
import i18n from '../../lib/i18n';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { RUNNING, runningPlan } from '../../test/planFixtures';
import { FEATURES, PACKAGES, features, order, packages } from '../../test/topupFixtures';
import { TopupPage } from './TopupPage';

const OPEN = 'POST /api/v1/billing/topups';

function Where() {
  const { pathname, search } = useLocation();
  return <p>{`at ${pathname}${search}`}</p>;
}

function show(routes: Record<string, Handler> = {}, url = '/billing/topups') {
  const calls = stubApi({
    [FEATURES]: features(),
    [PACKAGES]: packages(),
    [RUNNING]: runningPlan('basic'),
    ...routes,
  });
  renderRoute(
    '/billing/topups',
    url,
    <TopupPage />,
    <Route path="/billing/topups/:orderId" element={<Where />} />,
  );
  return calls;
}

const conflict = {
  status: 409,
  body: {
    status: 409,
    code: 'open_order_exists',
    orderId: 'o-old',
    description: 'Nạp 10.000 Điểm',
    amount: 60000,
    expiresAt: '2026-12-23T10:15:00Z',
  },
};

describe('TopupPage', () => {
  let restoreDialog: () => void;

  beforeEach(() => {
    setToken('t', true);
    restoreDialog = stubModalDialog();
  });

  afterEach(async () => {
    restoreDialog();
    vi.unstubAllGlobals();
    setToken(null);
    await i18n.changeLanguage('en');
  });

  it('shows the packages with the best-value mark on the largest of equal unit prices only', async () => {
    show();

    const cards = await screen.findAllByRole('listitem');
    expect(cards).toHaveLength(3);
    expect(within(cards[2]!).getByText('★ Best value')).toBeInTheDocument();
    expect(screen.getAllByText('★ Best value')).toHaveLength(1);
    expect(
      within(cards[0]!).getByRole('button', { name: 'Choose Top up 10,000 credits' }),
    ).toBeEnabled();
    expect(within(cards[0]!).getByText('About p1')).toBeInTheDocument();
    expect(screen.getByText('Test mode – no real money is transferred.')).toBeInTheDocument();
    expect(document.body.textContent).not.toMatch(/save \d|12 months|12 tháng|valid/i);
  });

  it('lets a member without a paid plan see the packages but choose none', async () => {
    show({ [RUNNING]: runningPlan() }, '/billing/topups?returnTo=%2Fworkflows%2Fw1');

    expect(await screen.findByText('This needs an active paid plan')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Upgrade to a paid plan' })).toHaveAttribute(
      'href',
      '/billing/plans?returnTo=%2Fworkflows%2Fw1',
    );
    const choose = screen.getAllByRole('button', { name: /^Choose / });
    expect(choose).toHaveLength(3);
    for (const button of choose) expect(button).toBeDisabled();
  });

  it('follows the active language for the package copy', async () => {
    await i18n.changeLanguage('vi');
    show();

    expect(
      await screen.findByRole('button', { name: 'Chọn gói Nạp 50.000 Điểm' }),
    ).toBeInTheDocument();
    expect(screen.getByText('Mô tả p2')).toBeInTheDocument();
  });

  it('says it is loading while the packages are on their way', async () => {
    show({ [PACKAGES]: () => new Promise(() => {}) });

    expect(await screen.findByRole('status', { name: 'Loading…' })).toBeInTheDocument();
  });

  it('says when no package is on sale', async () => {
    show({ [PACKAGES]: packages([]) });

    expect(await screen.findByText('No credit package is on sale right now.')).toBeInTheDocument();
  });

  it('offers a retry when the packages cannot be loaded', async () => {
    let reply = { status: 500, body: { status: 500 } as unknown };
    show({ [PACKAGES]: () => reply });
    const retry = await screen.findByRole('button', { name: 'Retry' });
    expect(screen.getByText('The credit packages could not be loaded.')).toBeInTheDocument();

    reply = packages() as typeof reply;
    await userEvent.setup().click(retry);
    expect(await screen.findAllByRole('listitem')).toHaveLength(3);
  });

  it('shows the packages and sells none when payment is switched off', async () => {
    show({ [FEATURES]: features({ simulatedTopups: false }) });

    expect(await screen.findByText(/Payment is not open yet/)).toBeInTheDocument();
    expect(await screen.findAllByRole('listitem')).toHaveLength(3);
    expect(
      screen.getByRole('button', { name: 'Top up 10,000 credits: coming soon' }),
    ).toBeDisabled();
    expect(screen.queryByRole('button', { name: /^Choose/ })).not.toBeInTheDocument();
  });

  it('opens an order and keeps the return path, ignoring a foreign one', async () => {
    const calls = show(
      { [OPEN]: { status: 200, body: order() } },
      '/billing/topups?returnTo=%2Fworkflows%2Fw1',
    );
    await userEvent
      .setup()
      .click(await screen.findByRole('button', { name: 'Choose Top up 50,000 credits' }));

    expect(
      await screen.findByText('at /billing/topups/o1?returnTo=%2Fworkflows%2Fw1'),
    ).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({ packageId: 'p2' });
  });

  it('drops a return address outside the app', async () => {
    show({ [OPEN]: { status: 200, body: order() } }, '/billing/topups?returnTo=%2F%2Fevil.example');
    await userEvent
      .setup()
      .click(await screen.findByRole('button', { name: 'Choose Top up 50,000 credits' }));

    expect(await screen.findByText('at /billing/topups/o1')).toBeInTheDocument();
  });

  it('asks to continue or replace when another package is open', async () => {
    let reply: unknown = conflict;
    const calls = show(
      { [OPEN]: () => reply as typeof conflict },
      '/billing/topups?returnTo=%2Fruns',
    );
    const user = userEvent.setup();
    const choose = await screen.findByRole('button', { name: 'Choose Top up 50,000 credits' });
    await user.click(choose);

    const dialog = await screen.findByRole('dialog', { name: 'You have an unfinished payment.' });
    expect(dialog).toHaveTextContent('Top up 10,000 credits, 60,000 ₫');
    expect(
      within(dialog).getByRole('button', { name: 'Continue the waiting order' }),
    ).toHaveFocus();

    await user.click(within(dialog).getByRole('button', { name: 'Close' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(choose).toHaveFocus();

    await user.click(choose);
    reply = { status: 200, body: order({ id: 'o2' }) };
    await user.click(await screen.findByRole('button', { name: 'Create a new order' }));
    expect(await screen.findByText('at /billing/topups/o2?returnTo=%2Fruns')).toBeInTheDocument();
    expect(calls.filter((call) => call.method === 'POST').at(-1)?.body).toEqual({
      packageId: 'p2',
      replaceOrderId: 'o-old',
    });
  });

  it('leads to the open order when the member continues', async () => {
    show({ [OPEN]: conflict });
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Choose Top up 50,000 credits' }));
    await user.click(await screen.findByRole('button', { name: 'Continue the waiting order' }));

    expect(await screen.findByText('at /billing/topups/o-old')).toBeInTheDocument();
  });

  it('says so when the order cannot be opened', async () => {
    show({ [OPEN]: { status: 500, body: { status: 500 } } });
    await userEvent
      .setup()
      .click(await screen.findByRole('button', { name: 'Choose Top up 50,000 credits' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'The order could not be created. Please try again.',
    );
  });
});
