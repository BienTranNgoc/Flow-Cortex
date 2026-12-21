import { setToken, type AdminSupportKbArticleSummary } from '@flow-cortex/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import i18n from '../../../lib/i18n';
import { ADMIN_ME, renderRoute, settled, staffMe, stubApi } from '../../../test/fakeApi';
import { ArticlesPage } from './ArticlesPage';

const ME = 'GET /api/v1/auth/me';
const LIST_PATH = 'GET /api/v1/admin/support/kb/articles';

function summary(
  overrides: Partial<AdminSupportKbArticleSummary> = {},
): AdminSupportKbArticleSummary {
  return {
    id: 'a1',
    slug: 'nap-credit',
    title: 'Nạp credit',
    status: 'published',
    groupId: 'g2',
    groupName: 'Credit',
    featuredPosition: 1,
    publishedAt: '2026-10-18T07:00:00Z',
    updatedAt: '2026-10-19T07:00:00Z',
    ...overrides,
  };
}

function renderArticles() {
  return renderRoute('/support/articles', '/support/articles', <ArticlesPage />);
}

beforeEach(() => setToken('admin-token-kb-articles', true));
afterEach(() => {
  setToken(null);
  vi.unstubAllGlobals();
});

describe('ArticlesPage', () => {
  it('warns while fewer than three published "Get started" articles remain', async () => {
    stubApi({
      [LIST_PATH]: {
        status: 200,
        body: {
          items: [
            summary(),
            summary({ id: 'a2', slug: 'bat-dau', title: 'Bắt đầu từ đâu?', featuredPosition: 3 }),
          ],
          publishedFeaturedCount: 2,
        },
      },
    });
    renderArticles();

    expect(await screen.findByText('Only 2/3 Get started articles')).toBeInTheDocument();
  });

  it('shows no warning once three published "Get started" articles exist', async () => {
    stubApi({
      [LIST_PATH]: { status: 200, body: { items: [summary()], publishedFeaturedCount: 3 } },
    });
    const { queryClient } = renderArticles();

    expect(await screen.findByRole('link', { name: 'Nạp credit' })).toBeInTheDocument();
    await settled(queryClient);
    expect(screen.queryByText(/Only \d\/3/)).not.toBeInTheDocument();
  });

  it('lists each article with its current group name, status and editor link, filterable by status', async () => {
    const archived: Partial<AdminSupportKbArticleSummary> = summary({
      id: 'a3',
      slug: 'cach-cu',
      title: 'Cách cũ',
      status: 'archived',
    });
    delete archived.featuredPosition;
    stubApi({
      [LIST_PATH]: {
        status: 200,
        body: {
          items: [summary({ groupName: 'Thanh toán' }), archived],
          publishedFeaturedCount: 1,
        },
      },
    });
    const user = userEvent.setup();
    renderArticles();

    const table = await screen.findByRole('table');
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows[0]).toHaveTextContent('Thanh toán');
    expect(rows[0]).toHaveTextContent('Published');
    expect(rows[0]).toHaveTextContent('Get started 1');
    expect(rows[0]).toHaveTextContent('10/19/2026, 14:00');
    expect(within(rows[0]!).getByRole('link', { name: 'Nạp credit' })).toHaveAttribute(
      'href',
      '/support/articles/a1',
    );
    expect(rows[1]).toHaveTextContent('Archived');

    const filter = screen.getByLabelText('Status');
    expect(
      within(filter)
        .getAllByRole('option')
        .map((option) => option.textContent),
    ).toEqual(['All statuses', 'Draft', 'Published', 'Archived']);
    expect(screen.getByRole('button', { name: 'Refresh' })).toBeInTheDocument();
    await user.selectOptions(filter, 'archived');
    expect(within(screen.getByRole('table')).getAllByRole('row').slice(1)).toHaveLength(1);
    expect(screen.getByRole('link', { name: 'Cách cũ' })).toBeInTheDocument();
  });

  describe('in Vietnamese', () => {
    beforeEach(async () => {
      await i18n.changeLanguage('vi');
    });
    afterEach(async () => {
      await i18n.changeLanguage('en');
    });

    it('shows the warning, statuses and Vietnam-time date in Vietnamese', async () => {
      stubApi({
        [LIST_PATH]: { status: 200, body: { items: [summary()], publishedFeaturedCount: 2 } },
      });
      renderArticles();

      expect(await screen.findByText('Chỉ còn 2/3 bài Bắt đầu')).toBeInTheDocument();
      const row = within(screen.getByRole('table')).getAllByRole('row')[1]!;
      expect(row).toHaveTextContent('Đã công bố');
      expect(row).toHaveTextContent('Bắt đầu 1');
      expect(row).toHaveTextContent('14:00 19/10/2026');
      expect(screen.getByLabelText('Trạng thái')).toBeInTheDocument();
    });
  });

  it('hides New article link without content.help_article.manage and shows it with manage', async () => {
    stubApi({
      [ME]: { status: 200, body: staffMe('VIEWER', ['content.help_article.view']) },
      [LIST_PATH]: { status: 200, body: { items: [summary()], publishedFeaturedCount: 3 } },
    });
    const { queryClient, unmount } = renderArticles();
    expect(await screen.findByRole('link', { name: 'Nạp credit' })).toBeInTheDocument();
    await settled(queryClient);
    expect(screen.queryByRole('link', { name: 'New article' })).not.toBeInTheDocument();
    unmount();

    stubApi({
      [ME]: { status: 200, body: ADMIN_ME },
      [LIST_PATH]: { status: 200, body: { items: [summary()], publishedFeaturedCount: 3 } },
    });
    renderArticles();
    expect(await screen.findByRole('link', { name: 'New article' })).toBeInTheDocument();
  });
});
