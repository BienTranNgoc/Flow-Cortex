import { setToken } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { Layout } from '../../app/Layout';
import { Topbar } from '../../app/Topbar';
import i18n from '../../lib/i18n';
import { renderRoute, settled, stubApi, type Handler } from '../../test/fakeApi';
import { stubMatchMedia } from '../../test/matchMedia';
import { stubModalDialog } from '../../test/modalDialog';
import { PLANS, planList, plans, RUNNING, runningPlan } from '../../test/planFixtures';
import { FEATURES, features } from '../../test/topupFixtures';
import { saleStripClosedKey } from './plans';
import { SaleStrip } from './SaleStrip';

const SALE_NAME = 'Upgrade, up to 48% off for Holiday Sale';
const plansPage = <Route path="/billing/plans" element={<p>plans page</p>} />;

function api(routes: Record<string, Handler> = {}) {
  return stubApi({ [FEATURES]: features(), [PLANS]: plans(), ...routes });
}

function topbar(showMenuButton = false) {
  return renderRoute(
    '/',
    '/',
    <Topbar
      showMenuButton={showMenuButton}
      drawerOpen={false}
      onOpenMenu={() => {}}
      theme="light"
      onToggleTheme={() => {}}
    />,
    plansPage,
  );
}

function strip(url = '/workflows') {
  return renderRoute('*', url, <SaleStrip />, plansPage);
}

/** Resolves once the features answer is in, so an absence check cannot pass too early. */
async function answered(calls: { path: string }[], rendered: ReturnType<typeof strip>) {
  await waitFor(() => expect(calls.some((call) => call.path === '/api/v1/features')).toBe(true));
  await settled(rendered.queryClient);
}

const plansCalls = (calls: { path: string }[]) =>
  calls.filter((call) => call.path === '/api/v1/billing/plans');

beforeEach(() => {
  setToken('t', true);
  window.localStorage.clear();
});

afterEach(async () => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  setToken(null);
  await i18n.changeLanguage('en');
});

describe('Upgrade in the header', () => {
  it('shows the largest discount, names the campaign and opens the plans', async () => {
    api();
    topbar();

    const link = await screen.findByRole('link', { name: SALE_NAME });
    expect(link).toHaveTextContent('Upgrade−48%');
    expect(link).toHaveAttribute('href', '/billing/plans');

    await userEvent.setup().click(link);
    expect(screen.getByText('plans page')).toBeInTheDocument();
  });

  it('is absent for a member on the highest plan', async () => {
    const calls = api({ [RUNNING]: runningPlan('professional') });
    const rendered = topbar();
    await waitFor(() => expect(plansCalls(calls)).toHaveLength(1));
    await waitFor(() =>
      expect(calls.some((call) => call.path === '/api/v1/billing/plan')).toBe(true),
    );
    await settled(rendered.queryClient);

    expect(screen.queryByRole('link', { name: /^Upgrade/ })).not.toBeInTheDocument();
  });

  it('is named in Vietnamese', async () => {
    await i18n.changeLanguage('vi');
    api();
    topbar();

    expect(
      await screen.findByRole('link', { name: 'Nâng cấp, Holiday Sale giảm đến 48%' }),
    ).toBeInTheDocument();
  });

  it.each([
    ['no sale runs', plans(planList(false))],
    ['the plans cannot be read', { status: 500, body: { status: 500 } }],
  ])('carries no percent when %s', async (_case, reply) => {
    const calls = api({ [PLANS]: reply });
    const rendered = topbar();
    await waitFor(() => expect(plansCalls(calls)).toHaveLength(1));
    await settled(rendered.queryClient);

    expect(screen.getByRole('link', { name: 'Upgrade' })).not.toHaveTextContent('%');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it.each([{ credits: false }, { simulatedTopups: false }])(
    'is absent, and the plans are not asked for, when %o',
    async (flags) => {
      const calls = api({ [FEATURES]: features(flags) });
      await answered(calls, topbar());

      expect(screen.queryByRole('link', { name: /^Upgrade/ })).not.toBeInTheDocument();
      expect(plansCalls(calls)).toHaveLength(0);
    },
  );
});

describe('Upgrade in the shell', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => restoreDialog());

  const upgradeLinks = () => document.querySelectorAll('a.upgrade-link');

  it('is in the header only at desktop width', async () => {
    api();
    stubMatchMedia(true);
    renderRoute('*', '/workflows', <Layout />, plansPage);

    const link = await within(screen.getByRole('banner')).findByRole('link', { name: SALE_NAME });
    expect([...upgradeLinks()]).toEqual([link]);
  });

  it('is in the drawer only below it, and choosing it closes the drawer', async () => {
    api();
    stubMatchMedia(false);
    const user = userEvent.setup();
    // The plans page is nested in the shell, so the drawer stays mounted across the navigation.
    renderRoute(
      '/unused',
      '/workflows',
      <p />,
      <Route element={<Layout />}>
        <Route path="/workflows" element={<p>workflows page</p>} />
        {plansPage}
      </Route>,
    );

    await user.click(screen.getByRole('button', { name: 'Open menu' }));
    const dialog = document.querySelector('dialog[open]') as HTMLElement;
    const link = await within(dialog).findByRole('link', { name: SALE_NAME });
    expect([...upgradeLinks()]).toEqual([link]);
    expect(within(screen.getByRole('banner')).queryByRole('link', { name: SALE_NAME })).toBeNull();

    await user.click(link);
    expect(screen.getByText('plans page')).toBeInTheDocument();
    expect(document.querySelector('dialog.nav-drawer')).toBeInTheDocument();
    expect(document.querySelector('dialog[open]')).toBeNull();
  });
});

describe('Sale strip', () => {
  it('names the campaign, the largest discount and its last day, and links to the plans', async () => {
    api();
    strip();

    const region = await screen.findByRole('region', { name: 'Holiday Sale' });
    expect(region).toHaveTextContent(
      'Holiday Sale: up to 48% off monthly plans, until the end of Jan 5, 2027',
    );
    expect(within(region).getByRole('link', { name: 'See prices' })).toHaveAttribute(
      'href',
      '/billing/plans',
    );
  });

  it('gives the last day in Vietnam time', async () => {
    api({ [PLANS]: plans(planList(true, { endsAt: '2027-01-05T18:00:00Z' })) });
    strip();

    expect(await screen.findByRole('region')).toHaveTextContent('Jan 6, 2027');
  });

  it('stays closed for its campaign and shows again for another', async () => {
    api();
    const first = strip();
    await userEvent
      .setup()
      .click(await screen.findByRole('button', { name: 'Close the offer notice' }));
    expect(screen.queryByRole('region')).not.toBeInTheDocument();
    expect(window.localStorage.getItem(saleStripClosedKey('hs2026'))).not.toBeNull();
    first.unmount();

    const calls = api();
    const reloaded = strip();
    await waitFor(() => expect(plansCalls(calls)).toHaveLength(1));
    await settled(reloaded.queryClient);
    expect(screen.queryByRole('region')).not.toBeInTheDocument();
    reloaded.unmount();

    api({
      [PLANS]: plans(planList(true, { slug: 'tet2027', name: 'Tết', nameEn: 'Lunar New Year' })),
    });
    strip();
    expect(await screen.findByRole('region', { name: 'Lunar New Year' })).toBeInTheDocument();
  });

  it('still closes when the browser refuses storage', async () => {
    const blocked = () => {
      throw new Error('blocked');
    };
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(blocked);
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(blocked);
    api();
    strip();

    await userEvent
      .setup()
      .click(await screen.findByRole('button', { name: 'Close the offer notice' }));

    expect(screen.queryByRole('region')).not.toBeInTheDocument();
  });

  it.each(['/workflows/w1/edit', '/chat', '/chat/history'])('is not shown on %s', async (url) => {
    const calls = api();
    await answered(calls, strip(url));

    expect(screen.queryByRole('region')).not.toBeInTheDocument();
  });

  it('is shown on a workflow page that does not fill the screen', async () => {
    api();
    strip('/workflows/w1');

    expect(await screen.findByRole('region')).toBeInTheDocument();
  });

  it.each([
    ['payment screens are off', { [FEATURES]: features({ simulatedTopups: false }) }],
    ['no sale runs', { [PLANS]: plans(planList(false)) }],
    ['the plans cannot be read', { [PLANS]: { status: 500, body: { status: 500 } } }],
  ])('is not shown when %s', async (_case, routes) => {
    const calls = api(routes);
    await answered(calls, strip());

    expect(screen.queryByRole('region')).not.toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });
});
