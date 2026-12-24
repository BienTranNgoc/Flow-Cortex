import { setToken } from '@flow-cortex/api-client';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, useLocation } from 'react-router-dom';
import i18n from '../../lib/i18n';
import { renderRoute, settled, stubApi, type Handler, type RecordedCall } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { PLANS, planList, plans, RUNNING, runningPlan } from '../../test/planFixtures';
import { FEATURES, features, order } from '../../test/topupFixtures';
import { PlansPage } from './PlansPage';

const OPEN_PLAN = 'POST /api/v1/billing/plan-orders';
const BALANCE = 'GET /api/v1/credits/balance';

function Where() {
  const { pathname, search } = useLocation();
  return <p>{`at ${pathname}${search}`}</p>;
}

let calls: RecordedCall[] = [];

function show(routes: Record<string, Handler> = {}) {
  calls = stubApi({
    [FEATURES]: features(),
    [PLANS]: plans(),
    [RUNNING]: runningPlan(),
    [BALANCE]: { status: 200, body: { balance: 40000, granted: 50000, planBalance: 30000 } },
    ...routes,
  });
  return renderRoute(
    '/billing/plans',
    '/billing/plans',
    <PlansPage />,
    <>
      <Route path="/billing/plans/upgrade/:planId" element={<Where />} />
      <Route path="/billing/topups/:orderId" element={<Where />} />
    </>,
  );
}

async function card(name: string) {
  const heading = await screen.findByRole('heading', { level: 3, name });
  return heading.closest('li') as HTMLElement;
}

describe('PlansPage', () => {
  let restoreDialog: () => void;

  beforeEach(() => {
    setToken('t', true);
    restoreDialog = stubModalDialog();
    // Before the last seven days of the fixture's running plan.
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date('2026-12-24T03:00:00Z'));
  });

  afterEach(async () => {
    vi.useRealTimers();
    restoreDialog();
    vi.unstubAllGlobals();
    setToken(null);
    await i18n.changeLanguage('en');
  });

  it('shows the four plans as the first tab of the billing hub, marked as a test', async () => {
    show();

    await card('Professional Plan');
    expect(screen.getAllByRole('heading', { level: 3 }).map((h) => h.textContent)).toEqual([
      'Free',
      'Starter Plan',
      'Advanced Plan',
      'Professional Plan',
    ]);
    const tabs = screen.getByRole('navigation', { name: 'Billing sections' });
    expect(tabs.querySelector('a')).toHaveAttribute('href', '/billing/plans');
    expect(tabs.querySelector('a')).toHaveAttribute('aria-current', 'page');
    expect(screen.getByText('Test mode – no real money is transferred.')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Current plan' })).not.toBeInTheDocument();
  });

  it('shows the sale price, the struck list price and the discount in words', async () => {
    show();
    const advanced = within(await card('Advanced Plan'));

    expect(advanced.getByText('1,099,000 ₫')).toBeInTheDocument();
    expect(advanced.getByText('1,999,000 ₫').tagName).toBe('S');
    expect(advanced.getByText('Regular price 1,999,000 ₫')).toBeInTheDocument();
    expect(advanced.getByRole('img', { name: '45% off for Holiday Sale' })).toHaveTextContent(
      '-45%',
    );
    expect(advanced.getByText('Holiday Sale')).toBeInTheDocument();
    expect(advanced.getByText('350,000 credits/month')).toBeInTheDocument();
    expect(advanced.getByText('/month (VAT included)')).toBeInTheDocument();
    expect(advanced.getByText('Tagline advanced')).toBeInTheDocument();
    expect(advanced.getByText('Feature advanced')).toBeInTheDocument();
  });

  it('marks the popular plan and says it is cheaper per credit when that is true', async () => {
    show();
    const advanced = await card('Advanced Plan');

    expect(within(advanced).getByText('Top pick')).toBeInTheDocument();
    expect(screen.getAllByText('Top pick')).toHaveLength(1);
    expect(
      within(advanced).getByText('Lower cost per credit than the Starter plan'),
    ).toBeInTheDocument();
  });

  it('shows list prices without sale marks, and drops the credit claim that is no longer true', async () => {
    show({ [PLANS]: plans(planList(false)) });
    const advanced = within(await card('Advanced Plan'));

    expect(advanced.getByText('1,999,000 ₫')).toBeInTheDocument();
    expect(advanced.getByText('Top pick')).toBeInTheDocument();
    expect(advanced.queryByRole('img')).not.toBeInTheDocument();
    expect(screen.queryByText('Holiday Sale')).not.toBeInTheDocument();
    expect(screen.queryByText(/Lower cost per credit/)).not.toBeInTheDocument();
  });

  it('marks Free as in use and offers every paid plan to a member on Free', async () => {
    show();
    const free = within(await card('Free'));

    expect(free.getByRole('button', { name: 'Current plan' })).toBeDisabled();
    expect(free.queryByText(/credits/)).not.toBeInTheDocument();
    expect(free.queryByText(/VAT included/)).not.toBeInTheDocument();
    for (const name of ['Starter', 'Advanced', 'Professional']) {
      expect(screen.getByRole('button', { name: `Upgrade to ${name}` })).toBeEnabled();
    }
  });

  it('opens a plan order at once for a member on Free', async () => {
    show({ [OPEN_PLAN]: { status: 200, body: order({ id: 'o7' }) } });

    await userEvent
      .setup()
      .click(await screen.findByRole('button', { name: 'Upgrade to Starter' }));

    expect(await screen.findByText('at /billing/topups/o7')).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({ planId: 'basic' });
  });

  it('puts an open top-up order to the member who chooses a plan', async () => {
    show({
      [OPEN_PLAN]: {
        status: 409,
        body: {
          status: 409,
          code: 'open_order_exists',
          orderId: 'o-old',
          description: 'Gói Cơ bản (1 tháng)',
          amount: 449000,
          expiresAt: '2026-12-23T10:15:00Z',
        },
      },
    });

    await userEvent
      .setup()
      .click(await screen.findByRole('button', { name: 'Upgrade to Advanced' }));

    const dialog = await screen.findByRole('dialog', { name: 'You have an unfinished payment.' });
    expect(dialog).toHaveTextContent('Starter plan (1 month), 449,000 ₫');
  });

  it('shows the running plan, leaves Free out and marks that plan as in use', async () => {
    show({ [RUNNING]: runningPlan('basic') });

    const region = await screen.findByRole('region', { name: 'Current plan' });
    expect(region).toHaveTextContent('Starter Plan');
    expect(region).toHaveTextContent('Jan 23, 2027');
    await waitFor(() => expect(region).toHaveTextContent('Plan credits left30,000'));
    expect(region).toHaveTextContent('Bought and gift credits left10,000');
    expect(screen.queryByRole('heading', { level: 3, name: 'Free' })).not.toBeInTheDocument();
    expect(
      within(await card('Starter Plan')).getByRole('button', { name: 'Current plan' }),
    ).toBeDisabled();
  });

  it('leads a higher plan to the upgrade confirmation', async () => {
    show({ [RUNNING]: runningPlan('basic') });

    await userEvent
      .setup()
      .click(await screen.findByRole('button', { name: 'Upgrade to Advanced' }));

    expect(screen.getByText('at /billing/plans/upgrade/advanced')).toBeInTheDocument();
  });

  it.each(['advanced', 'professional'] as const)(
    'explains a lower plan to a member on %s and charges nothing',
    async (running) => {
      show({ [RUNNING]: runningPlan(running) });

      const pick = await screen.findByRole('button', { name: 'Choose this plan: Starter' });
      expect(pick).toHaveTextContent('Choose this plan');
      await userEvent.setup().click(pick);

      expect(
        screen.getByRole('dialog', { name: 'A smaller plan starts at your renewal' }),
      ).toHaveTextContent('From Jan 16, 2027 you can choose');
      expect(calls.some((call) => call.method === 'POST')).toBe(false);
    },
  );

  it('offers a retry and no buying while the running plan cannot be read', async () => {
    let reply = { status: 500, body: { status: 500 } as unknown };
    show({ [RUNNING]: () => reply });

    expect(await screen.findByText('Your current plan could not be loaded.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Upgrade to/ })).not.toBeInTheDocument();

    reply = runningPlan() as typeof reply;
    await userEvent.setup().click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByRole('button', { name: 'Upgrade to Starter' })).toBeEnabled();
  });

  it('follows the active language', async () => {
    await i18n.changeLanguage('vi');
    show();
    const advanced = within(await card('Gói Nâng cao'));

    expect(advanced.getByText('Khẩu hiệu advanced')).toBeInTheDocument();
    expect(advanced.getByText('Quyền lợi advanced')).toBeInTheDocument();
    expect(advanced.getByText('1.099.000 ₫')).toBeInTheDocument();
    expect(advanced.getByRole('img', { name: 'Giảm 45% dịp Holiday Sale' })).toBeInTheDocument();
    expect(advanced.getByText('/tháng (bao gồm VAT)')).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: /^Nâng cấp / })).toHaveLength(3);
    expect(screen.getByRole('button', { name: 'Đang sử dụng' })).toBeDisabled();
  });

  it('shows placeholders while the plans are on their way', async () => {
    let asked = false;
    show({
      [PLANS]: () => {
        asked = true;
        return new Promise(() => {});
      },
    });

    // The features read shows the same placeholders, so wait until it has given way to the plans read.
    await waitFor(() => expect(asked).toBe(true));
    expect(screen.getByRole('status', { name: 'Loading…' })).toBeInTheDocument();
  });

  it('keeps the plans on screen when a later read fails', async () => {
    let reply = plans() as { status: number; body: unknown };
    const { queryClient } = show({ [PLANS]: () => reply });
    await card('Advanced Plan');

    reply = { status: 500, body: { status: 500 } };
    await act(() => queryClient.refetchQueries({ queryKey: ['billing', 'plans'] }));
    await settled(queryClient);

    expect(queryClient.getQueryState(['billing', 'plans'])?.status).toBe('error');
    expect(await card('Advanced Plan')).toBeInTheDocument();
    expect(screen.queryByText('The plans could not be loaded.')).not.toBeInTheDocument();
  });

  it('offers a retry when the plans cannot be loaded', async () => {
    let reply = { status: 500, body: { status: 500 } as unknown };
    show({ [PLANS]: () => reply });
    const retry = await screen.findByRole('button', { name: 'Retry' });
    expect(screen.getByText('The plans could not be loaded.')).toBeInTheDocument();

    reply = plans() as typeof reply;
    await userEvent.setup().click(retry);
    expect(await card('Advanced Plan')).toBeInTheDocument();
  });

  it('says when no plan is on sale', async () => {
    show({ [PLANS]: plans([]) });

    expect(await screen.findByText('No plan is on sale right now.')).toBeInTheDocument();
  });

  it.each([{ credits: false }, { simulatedTopups: false }])(
    'shows the prices and sells nothing when %o',
    async (flags) => {
      const { queryClient } = show({ [FEATURES]: features(flags) });

      expect(await screen.findByText(/Payment is not open yet/)).toBeInTheDocument();
      expect(within(await card('Advanced Plan')).getByText('1,099,000 ₫')).toBeInTheDocument();
      await settled(queryClient);
      for (const name of ['Starter', 'Advanced', 'Professional']) {
        expect(screen.getByRole('button', { name: `${name}: coming soon` })).toBeDisabled();
      }
      expect(within(await card('Free')).queryByRole('button')).not.toBeInTheDocument();
      expect(screen.queryByRole('button', { name: /^Upgrade to/ })).not.toBeInTheDocument();
      expect(screen.queryByText(/Test mode/)).not.toBeInTheDocument();
      expect(screen.queryByText('Your current plan could not be loaded.')).not.toBeInTheDocument();
      expect(calls.some((call) => `${call.method} ${call.path}` === RUNNING)).toBe(false);
    },
  );
});
