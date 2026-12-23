import { setToken } from '@flow-cortex/api-client';
import { screen } from '@testing-library/react';
import { renderRoute, settled, stubApi } from '../../test/fakeApi';
import { FEATURES, features } from '../../test/topupFixtures';
import { CreditsRefusal } from '../credits/CreditsRefusal';
import { WalletBadge } from '../credits/WalletBadge';
import { BillingHubHeader } from './BillingHubHeader';

function show(flags: Record<string, unknown>) {
  stubApi({ [FEATURES]: features(flags) });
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

  it.each([{}, { simulatedTopups: false, checkout: true }])(
    'adds the tab first, sends the wallet badge and the refusal to the top-up page when %o',
    async (flags) => {
      show(flags);

      expect(await screen.findAllByRole('link', { name: 'Top up credits' })).toHaveLength(2);
      const tabs = screen.getByRole('navigation', { name: 'Billing sections' });
      expect(tabs.querySelector('a')).toHaveAttribute('href', '/billing/topup');
      expect(screen.getByRole('link', { name: /credits, .*Open top-up/ })).toHaveAttribute(
        'href',
        '/billing/topup',
      );
      expect(screen.getByRole('alert').querySelector('a')).toHaveAttribute(
        'href',
        '/billing/topup?returnTo=%2Fworkflows%2Fw1%3Ftab%3Drun',
      );
    },
  );

  it.each([{ credits: false }, { simulatedTopups: false }])(
    'shows none of them when %o',
    async (flags) => {
      const { queryClient } = show(flags);
      await settled(queryClient);

      expect(screen.queryByRole('link', { name: 'Top up credits' })).not.toBeInTheDocument();
      expect(screen.getByRole('link', { name: /Open your profile/ })).toHaveAttribute('href', '/profile');
      expect(screen.getByRole('alert').querySelector('a')).toBeNull();
    },
  );
});
