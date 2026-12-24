import type { MarketplaceItem } from '@flow-cortex/api-client';
import { screen } from '@testing-library/react';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { MarketplaceCard } from './MarketplaceCard';

const ITEM: MarketplaceItem = {
  workflow: {
    id: 'w1',
    name: 'Ad Video',
    steps: [],
    available: true,
    allowFork: false,
    forkCount: 0,
    startInput: 'text',
    generateInsight: false,
    owned: true,
    bookmarked: false,
    inputFields: [],
  },
  authorName: 'Lan',
  rating: { average: null, count: 0 },
  membersLast30Days: 0,
  bookmarked: false,
};

describe('MarketplaceCard', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('leaves out an empty rating and a member count of zero', () => {
    stubApi({});
    renderRoute('/', '/', <MarketplaceCard item={ITEM} />);

    expect(screen.getByText('By Lan')).toBeInTheDocument();
    expect(screen.queryByText(/members? this month/)).not.toBeInTheDocument();
    expect(screen.queryByText(/Rated/)).not.toBeInTheDocument();
  });

  it('shows the rating and the member count once there are any', () => {
    stubApi({});
    renderRoute(
      '/',
      '/',
      <MarketplaceCard
        item={{ ...ITEM, rating: { average: 4.5, count: 2 }, membersLast30Days: 3 }}
      />,
    );

    expect(screen.getByText('3 members this month')).toBeInTheDocument();
    expect(screen.getByText(/^Rated 4\.5 out of 5 by 2 members/)).toBeInTheDocument();
  });
});
