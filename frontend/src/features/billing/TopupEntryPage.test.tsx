import { setToken } from '@flow-cortex/api-client';
import { screen } from '@testing-library/react';
import { Route } from 'react-router-dom';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { RUNNING, runningPlan } from '../../test/planFixtures';
import { FEATURES, PACKAGES, PACKS, features, packages } from '../../test/topupFixtures';
import { TopupEntryPage } from './TopupEntryPage';

function show(flags: Record<string, unknown>, url = '/billing/topup', packs = PACKS) {
  stubApi({
    [FEATURES]: features(flags),
    [PACKAGES]: packages(packs),
    [RUNNING]: runningPlan('basic'),
  });
  renderRoute(
    '/billing/topup',
    url,
    <TopupEntryPage />,
    <Route path="/billing/topups" element={<TopupEntryPage />} />,
  );
}

describe('TopupEntryPage', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    vi.unstubAllGlobals();
    setToken(null);
  });

  it('shows the packages', async () => {
    show({});

    expect(
      await screen.findByRole('button', { name: 'Choose Top up 10,000 credits' }),
    ).toBeInTheDocument();
  });

  it('leads the list address of VietQR orders here and keeps the way back', async () => {
    show({}, '/billing/topups?returnTo=%2Fruns', []);

    expect(await screen.findByRole('link', { name: 'Back to the workflow' })).toHaveAttribute(
      'href',
      '/runs',
    );
    expect(screen.getByRole('link', { name: 'Top up credits' })).toHaveAttribute(
      'aria-current',
      'page',
    );
  });
});
