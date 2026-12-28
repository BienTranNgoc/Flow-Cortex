import { setToken } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, useLocation } from 'react-router-dom';
import { renderRoute, settled, stubApi, type Handler, type RecordedCall } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { NEXT_STARTER, PLANS, plans, RUNNING, runningPlan } from '../../test/planFixtures';
import { FEATURES, features, order } from '../../test/topupFixtures';
import { RenewPlanPage } from './RenewPlanPage';

const OPEN_PLAN = 'POST /api/v1/billing/plan-orders';

function Where() {
  const { pathname, search } = useLocation();
  return <p>{`at ${pathname}${search}`}</p>;
}

let calls: RecordedCall[] = [];

function show(routes: Record<string, Handler> = {}, url = '/billing/renew') {
  calls = stubApi({
    [FEATURES]: features(),
    [PLANS]: plans(),
    [RUNNING]: runningPlan('basic'),
    ...routes,
  });
  return renderRoute(
    '/billing/renew',
    url,
    <RenewPlanPage />,
    <>
      <Route path="/billing/plans" element={<Where />} />
      <Route path="/billing/topups/:orderId" element={<Where />} />
    </>,
  );
}

async function card(name: string) {
  const heading = await screen.findByRole('heading', { level: 3, name });
  return within(heading.closest('li') as HTMLElement);
}

const openOrder = (description: string) => ({
  status: 409,
  body: {
    status: 409,
    code: 'open_order_exists',
    orderId: 'o-old',
    description,
    amount: 1099000,
    expiresAt: '2027-01-18T03:15:00Z',
  },
});

describe('RenewPlanPage', () => {
  let restoreDialog: () => void;

  beforeEach(() => {
    setToken('t', true);
    restoreDialog = stubModalDialog();
    // Five days before the fixture's running plan ends.
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date('2027-01-18T03:00:00Z'));
  });

  afterEach(() => {
    vi.useRealTimers();
    restoreDialog();
    vi.unstubAllGlobals();
    setToken(null);
  });

  it('suggests the running plan and says how the others differ at today’s prices', async () => {
    show();

    const starter = await card('Starter Plan');
    expect(starter.getByText('RECOMMENDED')).toBeInTheDocument();
    expect(starter.getByText('Keep current')).toBeInTheDocument();
    expect(starter.getByText('Same credits and price')).toBeInTheDocument();
    expect(starter.getByRole('button', { name: 'Renew this plan' })).toBeEnabled();
    const advanced = await card('Advanced Plan');
    expect(advanced.getByText('Higher plan')).toBeInTheDocument();
    expect(advanced.getByText('+210,000 credits/month')).toBeInTheDocument();
    expect(advanced.getByText('+650,000 ₫ per month')).toBeInTheDocument();
    expect(
      advanced.getByRole('button', { name: 'Choose this plan: Advanced' }),
    ).toBeInTheDocument();
    expect(screen.queryByRole('heading', { level: 3, name: 'Free' })).not.toBeInTheDocument();
    expect(
      screen.getByText(/Your Starter plan expires in 5 days \(Jan 23, 2027\)\./),
    ).toBeInTheDocument();
  });

  it('says what a lower plan gives less of', async () => {
    show({ [RUNNING]: runningPlan('advanced') });

    const starter = await card('Starter Plan');
    expect(starter.getByText('Lower plan')).toBeInTheDocument();
    expect(starter.getByText('-210,000 credits/month')).toBeInTheDocument();
    expect(starter.getByText('-650,000 ₫ per month')).toBeInTheDocument();
  });

  it('opens an order for the next period and keeps the way back', async () => {
    show(
      { [OPEN_PLAN]: { status: 200, body: order({ id: 'o7' }) } },
      '/billing/renew?returnTo=%2Fworkflows%2Fw1',
    );

    await userEvent
      .setup()
      .click(await screen.findByRole('button', { name: 'Choose this plan: Advanced' }));

    expect(
      await screen.findByText('at /billing/topups/o7?returnTo=%2Fworkflows%2Fw1'),
    ).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({
      planId: 'advanced',
      forNextPeriod: true,
    });
  });

  it.each([
    ['Gói Nâng cao (1 tháng)', 'Advanced plan (1 month), 1,099,000 ₫'],
    ['Gói Nâng cao (1 tháng, kỳ tiếp theo)', 'Advanced plan (1 month, next period), 1,099,000 ₫'],
  ])(
    'names the open order "%s" and replaces it with a next-period one',
    async (description, named) => {
      let posts = 0;
      show({
        [OPEN_PLAN]: () => {
          posts += 1;
          return posts === 1 ? openOrder(description) : { status: 200, body: order({ id: 'o8' }) };
        },
      });
      const user = userEvent.setup();

      await user.click(await screen.findByRole('button', { name: 'Renew this plan' }));
      const dialog = await screen.findByRole('dialog', { name: 'You have an unfinished payment.' });
      await waitFor(() => expect(dialog).toHaveTextContent(named));
      await user.click(within(dialog).getByRole('button', { name: 'Create a new order' }));

      expect(await screen.findByText('at /billing/topups/o8')).toBeInTheDocument();
      expect(calls.filter((call) => call.method === 'POST')[1]?.body).toEqual({
        planId: 'basic',
        forNextPeriod: true,
        replaceOrderId: 'o-old',
      });
    },
  );

  it('shows the server’s words on a refusal and reads the plan again', async () => {
    let reply = runningPlan('basic');
    show({
      [RUNNING]: () => reply,
      [OPEN_PLAN]: () => {
        reply = runningPlan('basic', { next: NEXT_STARTER });
        return {
          status: 409,
          body: {
            status: 409,
            code: 'next_plan_waiting',
            detail: 'You already bought a plan for your next period. Nothing has been charged.',
          },
        };
      },
    });

    await userEvent.setup().click(await screen.findByRole('button', { name: 'Renew this plan' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('You already bought a plan');
    expect(
      await screen.findByText('The Starter plan will start on Jan 23, 2027, already paid.'),
    ).toBeInTheDocument();
  });

  it('says from which day the next period can be bought when it is too early', async () => {
    vi.setSystemTime(new Date('2026-12-24T03:00:00Z'));
    show();

    expect(
      await screen.findByText('It is not time to buy your next cycle yet'),
    ).toBeInTheDocument();
    expect(screen.getByText(/From Jan 16, 2027 you can buy your next cycle/)).toHaveTextContent(
      'Nothing has been charged.',
    );
    expect(screen.queryByRole('button', { name: /plan/ })).not.toBeInTheDocument();
  });

  it('names a waiting plan and offers no other', async () => {
    show({ [RUNNING]: runningPlan('basic', { next: NEXT_STARTER }) });

    expect(
      await screen.findByText('The Starter plan will start on Jan 23, 2027, already paid.'),
    ).toBeInTheDocument();
    expect(screen.queryByRole('heading', { level: 3 })).not.toBeInTheDocument();
  });

  it('tells a member on Free that a paid plan is needed and leads to the plans', async () => {
    show({ [RUNNING]: runningPlan() });

    expect(await screen.findByText('This needs an active paid plan')).toBeInTheDocument();
    await userEvent.setup().click(screen.getByRole('link', { name: 'Upgrade to a paid plan' }));

    expect(screen.getByText('at /billing/plans')).toBeInTheDocument();
  });

  it('compares nothing with a plan that is no longer offered', async () => {
    show({ [RUNNING]: runningPlan('basic', { plan: { planId: 'legacy' } }) });

    await card('Advanced Plan');
    expect(screen.queryByText('RECOMMENDED')).not.toBeInTheDocument();
    expect(screen.queryByText('Higher plan')).not.toBeInTheDocument();
    expect(screen.queryByText('COMPARED TO THE CURRENT PERIOD')).not.toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: /^Choose this plan: / })).toHaveLength(3);
  });

  it('shows placeholders while the running plan is on its way', async () => {
    let asked = false;
    show({
      [RUNNING]: () => {
        asked = true;
        return new Promise(() => {});
      },
    });

    await waitFor(() => expect(asked).toBe(true));
    expect(screen.getByRole('status', { name: 'Loading…' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /plan/ })).not.toBeInTheDocument();
  });

  it.each([
    [RUNNING, 'Your current plan could not be loaded.'],
    [PLANS, 'The plans could not be loaded.'],
  ])('offers a retry and nothing to buy when %s fails', async (route, message) => {
    show({ [route]: { status: 500, body: { status: 500 } } });

    expect(await screen.findByRole('alert')).toHaveTextContent(message);
    expect(screen.getByRole('button', { name: 'Retry' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { level: 3 })).not.toBeInTheDocument();
  });

  it('goes back to the plans while payments are closed to the member', async () => {
    const { queryClient } = show({ [FEATURES]: features({ simulatedTopups: false }) });

    expect(await screen.findByText('at /billing/plans')).toBeInTheDocument();
    await settled(queryClient);
    expect(calls.some((call) => `${call.method} ${call.path}` === RUNNING)).toBe(false);
  });
});
