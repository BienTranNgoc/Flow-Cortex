import { setToken } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, useLocation } from 'react-router-dom';
import { renderRoute, settled, stubApi, type Handler, type RecordedCall } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import {
  ENDED_STARTER,
  NEXT_STARTER,
  PLANS,
  plans,
  RUNNING,
  runningPlan,
} from '../../test/planFixtures';
import { FEATURES, features } from '../../test/topupFixtures';
import { PlansPage } from './PlansPage';

const BALANCE = 'GET /api/v1/credits/balance';
const CREDIT = 'GET /api/v1/credits/topups/pay1';
const SKIP = 'POST /api/v1/billing/plan/simulated-time';
/** Five days before the fixture's running plan ends. */
const NEAR_THE_END = '2027-01-18T03:00:00Z';

const wallet = (balance: number, planBalance: number, lastPlanExpiry?: unknown) => ({
  status: 200,
  body: { balance, granted: 140000, planBalance, lastPlanExpiry: lastPlanExpiry ?? null },
});

function Where() {
  const { pathname, search } = useLocation();
  return <p>{`at ${pathname}${search}`}</p>;
}

let calls: RecordedCall[] = [];

function show(routes: Record<string, Handler> = {}, url = '/billing/plans') {
  calls = stubApi({
    [FEATURES]: features(),
    [PLANS]: plans(),
    [RUNNING]: runningPlan('basic'),
    [BALANCE]: wallet(40000, 30000),
    ...routes,
  });
  return renderRoute(
    '/billing/plans',
    url,
    <PlansPage />,
    <>
      <Route path="/billing/plans/upgrade/:planId" element={<Where />} />
      <Route path="/billing/renew" element={<Where />} />
    </>,
  );
}

const planCard = () => screen.findByRole('region', { name: 'Current plan' });
const count = (route: string) =>
  calls.filter((call) => `${call.method} ${call.path}` === route).length;

let restoreDialog: () => void;

beforeEach(() => {
  setToken('t', true);
  restoreDialog = stubModalDialog();
  vi.useFakeTimers({ toFake: ['Date'] });
  vi.setSystemTime(new Date('2026-12-24T03:00:00Z'));
});

afterEach(() => {
  vi.useRealTimers();
  restoreDialog();
  vi.unstubAllGlobals();
  setToken(null);
});

describe('the notices of the plans page', () => {
  it('says in the last seven days when the plan ends and links to the renewal page', async () => {
    vi.setSystemTime(new Date(NEAR_THE_END));
    show({}, '/billing/plans?returnTo=%2Fworkflows%2Fw1');

    const region = await planCard();
    expect(region).toHaveTextContent('Your Starter plan expires in 5 days (Jan 23, 2027).');
    expect(region).toHaveTextContent('Buy early — the new plan starts on Jan 23, 2027');
    expect(within(region).getByRole('link', { name: 'Renew' })).toHaveAttribute(
      'href',
      '/billing/renew?returnTo=%2Fworkflows%2Fw1',
    );
  });

  it('says nothing about the end before the last seven days', async () => {
    const { queryClient } = show();
    const region = await planCard();
    await settled(queryClient);

    expect(region).not.toHaveTextContent('expires in');
    expect(within(region).queryByRole('link', { name: 'Renew' })).not.toBeInTheDocument();
  });

  it('names the waiting plan and offers no renewal', async () => {
    vi.setSystemTime(new Date(NEAR_THE_END));
    show({ [RUNNING]: runningPlan('basic', { next: NEXT_STARTER }) });

    const region = await planCard();
    expect(region).toHaveTextContent('Already scheduled for the next period');
    expect(region).toHaveTextContent('The Starter plan will start on Jan 23, 2027, already paid.');
    expect(region).not.toHaveTextContent('expires in');
    expect(within(region).queryByRole('link', { name: 'Renew' })).not.toBeInTheDocument();
  });

  it('explains a lower plan in the last seven days and leads to the renewal page', async () => {
    vi.setSystemTime(new Date(NEAR_THE_END));
    show({ [RUNNING]: runningPlan('advanced') });
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Choose this plan: Starter' }));
    const dialog = screen.getByRole('dialog', { name: 'A smaller plan starts at your renewal' });
    expect(dialog).toHaveTextContent('on the Renewal page');
    await user.click(within(dialog).getByRole('link', { name: 'Open Renewal page' }));

    expect(screen.getByText('at /billing/renew')).toBeInTheDocument();
  });

  it.each([
    ['basic', 'Upgrade to Advanced', 'so you cannot upgrade right now'],
    ['advanced', 'Choose this plan: Starter', 'so you cannot choose another plan now'],
  ] as const)(
    'explains to a member on %s with a plan waiting why %s buys nothing',
    async (running, button, reason) => {
      show({ [RUNNING]: runningPlan(running, { next: NEXT_STARTER }) });

      await userEvent.setup().click(await screen.findByRole('button', { name: button }));

      const dialog = screen.getByRole('dialog', { name: 'Already scheduled for the next period' });
      expect(dialog).toHaveTextContent(reason);
      expect(dialog).toHaveTextContent('Nothing has been charged.');
      expect(screen.queryByText(/^at /)).not.toBeInTheDocument();
    },
  );

  it('says after an end that the member is on Free, what expired and what stayed', async () => {
    show({
      [RUNNING]: runningPlan(undefined, { ended: ENDED_STARTER }),
      [BALANCE]: wallet(10000, 0, { periodId: 'period1', amount: 8000 }),
    });

    const region = await planCard();
    expect(region).toHaveTextContent(
      'Your Starter plan ended on Jan 23, 2027. You are back on the Free plan.',
    );
    await waitFor(() =>
      expect(region).toHaveTextContent('8,000 unused plan credits have expired.'),
    );
    expect(region).toHaveTextContent('Your 10,000 bought and gift credits are still there');
    expect(within(region).getByText('Free')).toBeInTheDocument();
    for (const name of ['Starter', 'Advanced', 'Professional']) {
      expect(screen.getByRole('button', { name: `Upgrade to ${name}` })).toBeEnabled();
    }
    expect(screen.queryByRole('button', { name: /^Skip to/ })).not.toBeInTheDocument();
  });

  it('leaves out the removed credits while the removal of that period is not there', async () => {
    show({
      [RUNNING]: runningPlan(undefined, { ended: ENDED_STARTER }),
      [BALANCE]: wallet(10000, 0, { periodId: 'an-older-one', amount: 8000 }),
    });

    const region = await planCard();
    await waitFor(() => expect(region).toHaveTextContent('Your 10,000 bought and gift credits'));
    expect(region).not.toHaveTextContent('unused plan credits have expired');
  });

  const startedAhead = runningPlan('basic', {
    plan: {
      startedAt: '2027-01-23T03:00:00Z',
      endsAt: '2027-02-23T03:00:00Z',
      renewalOpensAt: '2027-02-15T17:00:00Z',
      boughtAhead: true,
    },
  });
  const arrived = {
    status: 200,
    body: { credited: true, amount: 140000, balance: 150000, carriedOver: 0, expired: 20000 },
  };

  it('says in the first days of a period bought ahead that it began', async () => {
    vi.setSystemTime(new Date('2027-01-24T03:00:00Z'));
    show({ [RUNNING]: startedAhead, [CREDIT]: arrived });

    const region = await planCard();
    expect(region).toHaveTextContent('Your new period has started on the Starter plan.');
    await waitFor(() => expect(region).toHaveTextContent('140,000 credits added.'));
    expect(region).toHaveTextContent('20,000 unused credits from the last period have expired.');
  });

  it('stops saying so after seven days', async () => {
    vi.setSystemTime(new Date('2027-01-31T03:00:00Z'));
    const { queryClient } = show({ [RUNNING]: startedAhead, [CREDIT]: arrived });

    const region = await planCard();
    await settled(queryClient);
    expect(region).not.toHaveTextContent('new period has started');
    expect(count(CREDIT)).toBe(0);
  });
});

describe('skipping plan time', () => {
  const inWindow = {
    plan: { endsAt: '2026-12-31T03:00:00Z', renewalOpensAt: '2026-12-23T17:00:00Z' },
  };
  const toWindow = () => screen.findByRole('button', { name: 'Skip to 7 days before the end' });
  const toEnd = () => screen.findByRole('button', { name: 'Skip to the end of the period' });

  it('moves to the last seven days, says so and keeps the focus on the plan', async () => {
    show({ [SKIP]: runningPlan('basic', inWindow) });

    await userEvent.setup().click(await toWindow());

    const heading = screen.getByRole('heading', { level: 2, name: 'Current plan' });
    await waitFor(() => expect(heading).toHaveFocus());
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({ to: 'renewal_window' });
    expect(document.querySelector('p[aria-live="polite"]')).toHaveTextContent(
      'Your Starter plan expires in 7 days',
    );
    expect(await toWindow()).toBeDisabled();
  });

  it('gives the reason beside the button that is already used up', async () => {
    vi.setSystemTime(new Date(NEAR_THE_END));
    show();

    const button = await toWindow();
    expect(button).toBeDisabled();
    expect(button).toHaveAccessibleDescription('Already in the last 7 days.');
    expect(await toEnd()).toBeEnabled();
  });

  it('reads the balance again until it shows the removal', async () => {
    let skipped = false;
    let readsAfter = 0;
    show({
      [SKIP]: () => {
        skipped = true;
        return runningPlan(undefined, { ended: ENDED_STARTER });
      },
      [BALANCE]: () => {
        if (skipped) readsAfter += 1;
        return readsAfter >= 2
          ? wallet(10000, 0, { periodId: 'period1', amount: 30000 })
          : wallet(40000, 30000);
      },
    });

    await userEvent.setup().click(await toEnd());

    expect(
      await screen.findByText('30,000 unused plan credits have expired.', {}, { timeout: 4000 }),
    ).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({ to: 'period_end' });
  });

  it('stops reading once the page is left', async () => {
    const { unmount } = show({ [SKIP]: runningPlan(undefined, { ended: ENDED_STARTER }) });

    await userEvent.setup().click(await toEnd());
    // Said twice: in the card and to assistive technology.
    await screen.findAllByText(/You are back on the Free plan/);
    unmount();
    const reads = count(BALANCE);
    await new Promise((resolve) => setTimeout(resolve, 1500));

    expect(count(BALANCE)).toBe(reads);
  });

  it.each([
    [409, 'Your plan is already in its last 7 days', 'Your plan is already in its last 7 days'],
    [500, 'internal', 'The time could not be skipped. Please try again.'],
  ])('says why nothing moved after a %i', async (status, detail, shown) => {
    show({ [SKIP]: { status, body: { status, detail } } });

    await userEvent.setup().click(await toEnd());

    expect(await screen.findByRole('alert')).toHaveTextContent(shown);
    if (status === 409) await waitFor(() => expect(count(RUNNING)).toBe(2));
  });

  it('takes the card away once the skip is switched off', async () => {
    show({ [SKIP]: { status: 503, body: { status: 503 } } });

    await userEvent.setup().click(await toEnd());

    expect(await screen.findByRole('alert')).toHaveTextContent('Payment is not open yet.');
    expect(screen.queryByRole('button', { name: /^Skip to/ })).not.toBeInTheDocument();
  });

  it('is not offered while the simulation is closed to the member', async () => {
    const { queryClient } = show({ [FEATURES]: features({ simulatedTopups: false }) });

    await screen.findByText(/Payment is not open yet/);
    await settled(queryClient);
    expect(screen.queryByRole('button', { name: /^Skip to/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Current plan' })).not.toBeInTheDocument();
  });
});
