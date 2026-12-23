import {
  setToken,
  type CommunityReportRow,
  type MeResponsePermissionsItem,
} from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { NAV, reachableItems } from '../../app/shell/nav';
import { stubDialogElement } from '../../test/dialog';
import {
  ADMIN_ME,
  renderRoute,
  settled,
  staffMe,
  stubApi,
  type FakeReply,
  type Handler,
} from '../../test/fakeApi';
import { CommunityReportsPage } from './CommunityReportsPage';

const LIST = '/api/v1/admin/community-reports';
const POST: CommunityReportRow = {
  id: 'p1',
  kind: 'post',
  authorName: 'Ann Tran',
  authorUsername: 'ann',
  body: 'Buy my course',
  images: [{ id: 'i1', url: 'https://store/i1', width: 40, height: 30 }],
  hidden: false,
  openReports: 3,
  reasons: [
    { reason: 'scam', count: 2 },
    { reason: 'spam', count: 1 },
  ],
  notes: ['Asks for money'],
  lastReportedAt: '2026-12-23T03:00:00Z',
};
const HIDDEN_REPLY: CommunityReportRow = {
  ...POST,
  id: 'r1',
  kind: 'reply',
  body: 'Rude words',
  images: [],
  hidden: true,
  openReports: 0,
  notes: [],
};
const page = (items: CommunityReportRow[]): FakeReply => ({
  status: 200,
  body: { items, page: 0, size: 20, total: items.length },
});

function open(routes: Record<string, Handler>, me: object = ADMIN_ME) {
  const calls = stubApi({ 'GET /api/v1/auth/me': { status: 200, body: me }, ...routes });
  renderRoute('/community-reports', '/community-reports', <CommunityReportsPage />);
  return calls;
}

describe('CommunityReportsPage', () => {
  stubDialogElement();
  beforeEach(() => setToken('admin-token-community-reports', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('shows the reported content with its images, reasons, notes and state', async () => {
    const calls = open({ [`GET ${LIST}`]: page([POST, HIDDEN_REPLY]) });

    const row = within((await screen.findByText('Buy my course')).closest('tr')!);
    expect(row.getByText('Post')).toBeInTheDocument();
    expect(row.getByText('Ann Tran (@ann)')).toBeInTheDocument();
    expect(row.getByRole('img', { name: 'Image 1 in the post by Ann Tran' })).toHaveAttribute(
      'src',
      'https://store/i1',
    );
    expect(row.getByText('Waiting: 3')).toBeInTheDocument();
    expect(row.getByText('Scam or fraud: 2')).toBeInTheDocument();
    expect(row.getByText('Asks for money')).toBeInTheDocument();
    expect(row.getByText('Visible')).toBeInTheDocument();
    const reply = within(screen.getByText('Rude words').closest('tr')!);
    expect(reply.getByText('Hidden')).toBeInTheDocument();
    expect(calls.find((call) => call.path === LIST)?.query.get('status')).toBe('open');
  });

  it('reads the handled reports when that filter is chosen', async () => {
    const calls = open({ [`GET ${LIST}`]: page([POST]) });
    await screen.findByRole('table');

    await userEvent.selectOptions(screen.getByLabelText('Status'), 'handled');

    await waitFor(() => expect(calls.at(-1)?.query.get('status')).toBe('handled'));
    expect(calls.at(-1)?.query.get('page')).toBe('0');
  });

  it('asks before it hides, then says so and reads the list again', async () => {
    let items = [POST];
    const calls = open({
      [`GET ${LIST}`]: () => page(items),
      [`POST ${LIST}/post/p1/hide`]: () => {
        items = [];
        return { status: 204 };
      },
    });

    await userEvent.click(await screen.findByRole('button', { name: 'Hide the post by Ann Tran' }));
    const dialog = within(screen.getByRole('dialog', { name: 'Hide this post?' }));
    expect(calls.some((call) => call.method === 'POST')).toBe(false);
    await userEvent.click(dialog.getByRole('button', { name: 'Hide' }));

    const done = await screen.findByText('The content is hidden. Its author is told.');
    await waitFor(() => expect(done).toHaveFocus());
    expect(await screen.findByText('No report is waiting')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('sends nothing when the confirmation is cancelled', async () => {
    const calls = open({ [`GET ${LIST}`]: page([POST]) });

    await userEvent.click(await screen.findByRole('button', { name: 'Hide the post by Ann Tran' }));
    const dialog = within(screen.getByRole('dialog'));
    await userEvent.click(dialog.getByRole('button', { name: 'Cancel' }));

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(calls.some((call) => call.method === 'POST')).toBe(false);
  });

  it('keeps the dialog open with the reason when hiding fails', async () => {
    open({
      [`GET ${LIST}`]: page([POST]),
      [`POST ${LIST}/post/p1/hide`]: { status: 404, body: { status: 404, detail: 'It is gone.' } },
    });

    await userEvent.click(await screen.findByRole('button', { name: 'Hide the post by Ann Tran' }));
    const dialog = within(screen.getByRole('dialog'));
    await userEvent.click(dialog.getByRole('button', { name: 'Hide' }));

    expect(await dialog.findByRole('alert')).toHaveTextContent('It is gone.');
    expect(screen.getAllByRole('alert')).toHaveLength(1);
  });

  it('dismisses and restores without a question', async () => {
    const calls = open({
      [`GET ${LIST}`]: page([POST, HIDDEN_REPLY]),
      [`POST ${LIST}/post/p1/dismiss`]: { status: 204 },
      [`POST ${LIST}/reply/r1/restore`]: { status: 204 },
    });

    await userEvent.click(
      await screen.findByRole('button', { name: 'Dismiss the post by Ann Tran' }),
    );
    expect(
      await screen.findByText('The reports are dismissed. The content stays.'),
    ).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Restore the reply by Ann Tran' }));
    expect(await screen.findByText('The content is shown again.')).toBeInTheDocument();

    expect(calls.filter((call) => call.method === 'POST').map((call) => call.path)).toEqual([
      `${LIST}/post/p1/dismiss`,
      `${LIST}/reply/r1/restore`,
    ]);
  });

  it.each<[MeResponsePermissionsItem[], string[]]>([
    [['moderation.report.view'], []],
    [['moderation.report.view', 'moderation.content.hide'], []],
    [['moderation.report.view', 'moderation.report.resolve'], ['Dismiss the post by Ann Tran']],
    [
      ['moderation.report.view', 'moderation.report.resolve', 'moderation.content.hide'],
      [
        'Hide the post by Ann Tran',
        'Dismiss the post by Ann Tran',
        'Restore the reply by Ann Tran',
      ],
    ],
  ])('offers with %j only %j', async (keys, names) => {
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: staffMe('OPERATION_MANAGER', keys) },
      [`GET ${LIST}`]: page([POST, HIDDEN_REPLY]),
    });
    const { queryClient } = renderRoute(
      '/community-reports',
      '/community-reports',
      <CommunityReportsPage />,
    );

    const table = within(await screen.findByRole('table'));
    await settled(queryClient);
    await waitFor(() =>
      expect(
        table.queryAllByRole('button').map((button) => button.getAttribute('aria-label')),
      ).toEqual(names),
    );
  });

  it('leads back from a later page that has emptied', async () => {
    const calls = open({
      [`GET ${LIST}`]: { status: 200, body: { items: [], page: 1, size: 20, total: 20 } },
    });

    expect(await screen.findByText('No items on this page.')).toBeInTheDocument();
    expect(screen.queryByText('No report is waiting')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Back to first page' })).toBeInTheDocument();
    expect(calls.some((call) => call.path === LIST)).toBe(true);
  });

  it('retries a failed read and says when nothing waits', async () => {
    let reply: FakeReply = { status: 500, body: { status: 500 } };
    open({ [`GET ${LIST}`]: () => reply });
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not load the reports.');

    reply = page([]);
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByText('No report is waiting')).toBeInTheDocument();
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  });
});

describe('community reports navigation entry', () => {
  it('sits beside the reported workflows and needs the report view key', () => {
    const paths = NAV.find((group) => group.id === 'workflow-ops')?.items.map((item) => item.path);
    expect(paths?.indexOf('/community-reports')).toBe(
      (paths?.indexOf('/workflow-reports') ?? Number.NaN) + 1,
    );
    const reach = (keys: MeResponsePermissionsItem[]) =>
      reachableItems(staffMe('CUSTOMER_SUPPORT', keys)).map((item) => item.path);
    expect(reach(['moderation.report.view'])).toContain('/community-reports');
    expect(reach(['moderation.content.hide'])).not.toContain('/community-reports');
  });
});
