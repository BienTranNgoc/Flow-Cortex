import type { TrashItem } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { TrashFeatureGate } from './TrashFeatureGate';
import { TrashPage } from './TrashPage';

const TRASH = '/api/v1/trash';

const WORKFLOW: TrashItem = {
  type: 'workflow',
  id: 'w1',
  name: 'Caption clips',
  location: 'Workflows',
  deletedAt: '2026-12-20T08:00:00Z',
  deletedBy: 'member',
  deletedByName: 'An',
  expiresAt: '2027-01-19T08:00:00Z',
  remainingDays: 27,
};
const ASSET: TrashItem = {
  ...WORKFLOW,
  type: 'asset',
  id: 'a1',
  name: 'Logo.png',
  location: 'Library',
  remainingDays: 1,
};

const listOf = (items: TrashItem[], total = items.length) => ({
  status: 200,
  body: { items, page: 0, size: 20, total, counts: { all: 2, workflow: 1, asset: 1 } },
});
const DONE = { status: 200, body: { succeeded: [], skipped: [] } };
const conflict = (detail: string) => ({ status: 409, body: { status: 409, detail } });

function open(routes: Record<string, Handler>) {
  const calls = stubApi(routes);
  renderRoute('/trash', '/trash', <TrashPage />);
  return { calls, user: userEvent.setup() };
}

/** The list answers `before` until a write is accepted, then `after`. */
function listThatChanges(before: TrashItem[], after: TrashItem[]) {
  let changed = false;
  return {
    list: () => listOf(changed ? after : before),
    write: () => {
      changed = true;
      return DONE;
    },
  };
}

describe('TrashPage', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  it('lists each item with its type, name and days left', async () => {
    open({ [`GET ${TRASH}`]: listOf([WORKFLOW, ASSET]) });

    const [first, second] = await screen.findAllByRole('listitem');

    expect(within(first!).getByText('Caption clips')).toBeInTheDocument();
    expect(within(first!).getByText(/Workflow · Deleted/)).toBeInTheDocument();
    expect(within(first!).getByText('27 days left')).toBeInTheDocument();
    expect(within(second!).getByText('1 day left')).toBeInTheDocument();
  });

  it('says that uploads in the Trash still count towards storage', async () => {
    open({ [`GET ${TRASH}`]: listOf([ASSET]) });

    expect(
      await screen.findByText(/files you uploaded to the Library still count towards your storage/),
    ).toBeInTheDocument();
  });

  it('says whether the member or staff deleted an item', async () => {
    open({
      [`GET ${TRASH}`]: listOf([WORKFLOW, { ...ASSET, deletedBy: 'staff', deletedByName: null }]),
    });

    const [mine, theirs] = await screen.findAllByRole('listitem');

    expect(within(mine!).getByText(/Deleted .+ by you \(An\)/)).toBeInTheDocument();
    expect(within(theirs!).getByText(/Deleted .+ by FlowCortex staff/)).toBeInTheDocument();
  });

  it('restores an item, says so and moves focus to the heading', async () => {
    const { list, write } = listThatChanges([WORKFLOW, ASSET], [ASSET]);
    const { calls, user } = open({ [`GET ${TRASH}`]: list, [`POST ${TRASH}/restore`]: write });

    await user.click(await screen.findByRole('button', { name: 'Restore Caption clips' }));

    expect(await screen.findByText(/restored as a private workflow/)).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({
      items: [{ type: 'workflow', id: 'w1' }],
    });
    await waitFor(() => expect(screen.queryByText('Caption clips')).not.toBeInTheDocument());
    expect(screen.getByRole('heading', { name: 'Trash' })).toHaveFocus();
  });

  it('deletes forever only after the confirmation', async () => {
    const { list, write } = listThatChanges([ASSET], []);
    const { calls, user } = open({ [`GET ${TRASH}`]: list, [`POST ${TRASH}/purge`]: write });
    const writes = () => calls.filter((call) => call.method === 'POST');

    await user.click(await screen.findByRole('button', { name: 'Delete Logo.png forever' }));
    const dialog = screen.getByRole('dialog', { name: 'Delete forever?' });
    expect(writes()).toHaveLength(0);
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(writes()).toHaveLength(0);

    await user.click(screen.getByRole('button', { name: 'Delete Logo.png forever' }));
    await user.click(
      within(screen.getByRole('dialog')).getByRole('button', { name: 'Delete forever' }),
    );

    expect(await screen.findByText('Your Trash is empty.')).toBeInTheDocument();
    expect(writes()).toEqual([
      expect.objectContaining({
        path: `${TRASH}/purge`,
        body: { items: [{ type: 'asset', id: 'a1' }] },
      }),
    ]);
  });

  it('shows the reason the server gives for a refused restore or delete', async () => {
    const { user } = open({
      [`GET ${TRASH}`]: listOf([WORKFLOW]),
      [`POST ${TRASH}/restore`]: conflict('It cannot come back yet'),
      [`POST ${TRASH}/purge`]: conflict('A run is still going'),
    });

    await user.click(await screen.findByRole('button', { name: 'Restore Caption clips' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('It cannot come back yet');

    await user.click(screen.getByRole('button', { name: 'Delete Caption clips forever' }));
    const dialog = screen.getByRole('dialog');
    await user.click(within(dialog).getByRole('button', { name: 'Delete forever' }));
    expect(await within(dialog).findByText('A run is still going')).toBeInTheDocument();
    expect(dialog).toBeInTheDocument();
  });

  it('asks for one type when the filter changes', async () => {
    const { user } = open({ [`GET ${TRASH}`]: listOf([WORKFLOW, ASSET]) });
    await screen.findByText('Logo.png');

    await user.selectOptions(screen.getByLabelText('Type'), 'Asset (1)');

    await waitFor(() =>
      expect(vi.mocked(fetch).mock.calls.at(-1)?.[0]).toContain('type=asset'),
    );
  });

  it('offers a retry when the list cannot be loaded', async () => {
    let failed = false;
    const { user } = open({
      [`GET ${TRASH}`]: () => {
        if (failed) return listOf([ASSET]);
        failed = true;
        return { status: 500, body: { status: 500 } };
      },
    });

    expect(await screen.findByText('Could not load the Trash.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByText('Logo.png')).toBeInTheDocument();
  });
});

describe('TrashFeatureGate', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it.each([
    [true, 'the trash'],
    [false, 'home'],
  ])('with the switch %s shows %s', async (trash, shown) => {
    stubApi({ 'GET /api/v1/features': { status: 200, body: { trash } } });
    renderRoute(
      '/trash',
      '/trash',
      <TrashFeatureGate>
        <p>the trash</p>
      </TrashFeatureGate>,
      <Route path="/" element={<p>home</p>} />,
    );

    expect(await screen.findByText(shown)).toBeInTheDocument();
  });
});
