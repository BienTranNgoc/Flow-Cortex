import { setToken } from '@flow-cortex/api-client';
import { screen, waitFor } from '@testing-library/react';
import { renderRoute, settled, stubApi } from '../../test/fakeApi';
import { RUNNING, runningPlan } from '../../test/planFixtures';
import { FEATURES, features } from '../../test/topupFixtures';
import { CreditsRefusal } from '../credits/CreditsRefusal';
import { WalletBadge } from '../credits/WalletBadge';
import { BillingHubHeader } from './BillingHubHeader';

function show(flags: Record<string, unknown>, running = runningPlan('basic')) {
  stubApi({ [FEATURES]: features(flags), [RUNNING]: running });
  return renderRoute(
    '/workflows/:id',
    { pathname: '/workflows/w1', search: '?tab=run' },
    <>
      <BillingHubHeader />
      <WalletBadge wallet={{ balance: 10, granted: 100 }} />
      <CreditsRefusal message="Not enough credits" busy={false} />
    </>,
  );
}

describe('top-up entry points', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    vi.unstubAllGlobals();
    setToken(null);
  });

  it('adds the tabs first, sends the wallet badge and the refusal to the payment pages', async () => {
    show({});

    await waitFor(() =>
      expect(screen.getAllByRole('link', { name: 'Top up credits' })).toHaveLength(2),
    );
    const tabs = screen.getByRole('navigation', { name: 'Billing sections' });
    expect([...tabs.querySelectorAll('a')].slice(0, 2).map((a) => a.getAttribute('href'))).toEqual([
      '/billing/plans',
      '/billing/topup',
    ]);
    expect(screen.queryByRole('link', { name: 'Upgrade to a paid plan' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: /credits, .*Open top-up/ })).toHaveAttribute(
      'href',
      '/billing/topup',
    );
    expect(screen.getByRole('alert').querySelector('a')).toHaveAttribute(
      'href',
      '/billing/topup?returnTo=%2Fworkflows%2Fw1%3Ftab%3Drun',
    );
  });

  it('sends a refused member without a paid plan to the plans', async () => {
    show({}, runningPlan());

    const link = await screen.findByRole('link', { name: 'Upgrade to a paid plan' });
    expect(screen.getByRole('alert')).toContainElement(link);
    expect(link).toHaveAttribute('href', '/billing/plans?returnTo=%2Fworkflows%2Fw1%3Ftab%3Drun');
    expect(screen.getAllByRole('link', { name: 'Top up credits' })).toHaveLength(1);
  });

  it.each([{ credits: false }, { simulatedTopups: false }])(
    'keeps the tabs, which show prices, and offers no other way in when %o',
    async (flags) => {
      const { queryClient } = show(flags);
      await settled(queryClient);

      const tabs = screen.getByRole('navigation', { name: 'Billing sections' });
      const topups = screen.getAllByRole('link', { name: 'Top up credits' });
      expect(topups).toHaveLength(1);
      expect(tabs).toContainElement(topups[0] as HTMLElement);
      expect(tabs).toContainElement(screen.getByRole('link', { name: 'Monthly plans' }));
      expect(
        screen.queryByRole('link', { name: 'Upgrade to a paid plan' }),
      ).not.toBeInTheDocument();
      expect(screen.getByRole('link', { name: /Open your profile/ })).toHaveAttribute(
        'href',
        '/profile',
      );
      expect(screen.getByRole('alert').querySelector('a')).toBeNull();
    },
  );
});
