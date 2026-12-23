import { setToken } from '@flow-cortex/api-client';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import i18n from '../../lib/i18n';
import { renderRoute, settled, stubApi, type Handler } from '../../test/fakeApi';
import { PLANS, planList, plans } from '../../test/planFixtures';
import { FEATURES, features } from '../../test/topupFixtures';
import { PlansPage } from './PlansPage';

function show(routes: Record<string, Handler> = {}) {
  stubApi({ [FEATURES]: features(), [PLANS]: plans(), ...routes });
  return renderRoute('/billing/plans', '/billing/plans', <PlansPage />);
}

async function card(name: string) {
  const heading = await screen.findByRole('heading', { level: 3, name });
  return heading.closest('li') as HTMLElement;
}

describe('PlansPage', () => {
  beforeEach(() => setToken('t', true));

  afterEach(async () => {
    vi.unstubAllGlobals();
    setToken(null);
    await i18n.changeLanguage('en');
  });

  it('shows the four plans as the first tab of the billing hub, with the note and top-up link', async () => {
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
    const note = screen.getByText(/Paid plans open soon/);
    expect(within(note).getByRole('link', { name: 'Top up credits' })).toHaveAttribute(
      'href',
      '/billing/topups',
    );
  });

  it('shows the sale price, the struck list price and the discount in words', async () => {
    show();
    const advanced = within(await card('Advanced Plan'));

    expect(advanced.getByText('1,099,000 ₫')).toBeInTheDocument();
    expect(advanced.getByText('1,999,000 ₫').tagName).toBe('S');
    expect(advanced.getByText('Regular price 1,999,000 ₫')).toBeInTheDocument();
    expect(advanced.getByRole('img', { name: '45% off for Holiday Sale' })).toHaveTextContent('-45%');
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

  it('offers no button that can be pressed, and no credit line or unit on Free', async () => {
    show();
    const free = within(await card('Free'));

    expect(free.getByRole('button', { name: 'Current plan' })).toBeDisabled();
    expect(free.queryByText(/credits/)).not.toBeInTheDocument();
    expect(free.queryByText(/VAT included/)).not.toBeInTheDocument();
    const soon = screen.getAllByRole('button', { name: 'Coming soon' });
    expect(soon).toHaveLength(3);
    for (const button of soon) expect(button).toBeDisabled();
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
    expect(screen.getAllByRole('button', { name: 'Sắp mở bán' })).toHaveLength(3);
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
    'says payment is off and shows no plan when %o',
    async (flags) => {
      const { queryClient } = show({ [FEATURES]: features(flags) });

      expect(await screen.findByText(/Payment is not open yet/)).toBeInTheDocument();
      await settled(queryClient);
      expect(screen.queryByRole('heading', { level: 3 })).not.toBeInTheDocument();
      expect(screen.queryByRole('link', { name: 'Monthly plans' })).not.toBeInTheDocument();
    },
  );
});
