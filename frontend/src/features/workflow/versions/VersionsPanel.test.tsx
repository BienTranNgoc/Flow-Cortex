import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type FakeReply } from '../../../test/fakeApi';
import { requestedUrls, version, VERSIONS, workflow } from './versionsFixtures';
import { VersionsPanel } from './VersionsPanel';

const LIST = `GET ${VERSIONS}`;
const PIN = 'GET /api/v1/workflows/w1/pin';

const THREE = {
  status: 200,
  body: {
    items: [
      version(3, { source: 'hotfix' }),
      version(2, { source: 'manual', published: true }),
      version(1, { source: 'publish' }),
    ],
    nextBeforeVersion: null,
  },
};

function renderPanel(owned: boolean, productVideo = false) {
  return renderRoute(
    '/',
    '/',
    <VersionsPanel workflow={workflow(owned)} productVideo={productVideo} />,
  );
}

async function openPanel() {
  const user = userEvent.setup();
  await user.click(screen.getByRole('button', { name: 'Versions' }));
  return user;
}

const rowOf = (n: number) =>
  screen.getByRole('heading', { name: `Version ${n}` }).closest('li') as HTMLElement;

describe('VersionsPanel', () => {
  it('gives the owner every write control, Rename only on saved and hotfix rows, and no Pin', async () => {
    const calls = stubApi({ [LIST]: THREE });
    renderPanel(true);
    await openPanel();

    await screen.findByRole('heading', { name: 'Version 3' });
    expect(screen.getByRole('button', { name: 'Save version' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Hotfix' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Compare versions' })).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: 'Roll back' })).toHaveLength(3);
    expect(screen.getAllByRole('button', { name: 'Rename' })).toHaveLength(2);
    expect(within(rowOf(1)).queryByRole('button', { name: 'Rename' })).not.toBeInTheDocument();
    expect(within(rowOf(3)).getByRole('button', { name: 'Rename' })).toBeInTheDocument();
    // The published row cannot be set as published again.
    expect(screen.getAllByRole('button', { name: 'Set as published' })).toHaveLength(2);
    expect(
      within(rowOf(2)).queryByRole('button', { name: 'Set as published' }),
    ).not.toBeInTheDocument();
    expect(within(rowOf(2)).getByText('Published')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Pin' })).not.toBeInTheDocument();
    expect(calls.some((call) => call.path.endsWith('/pin'))).toBe(false);
  });

  it('gives a non-owner Pin and Compare and no write control', async () => {
    stubApi({ [LIST]: THREE, [PIN]: { status: 200, body: { pinnedVersion: null } } });
    renderPanel(false);
    await openPanel();

    await screen.findByRole('heading', { name: 'Version 3' });
    expect(screen.getAllByRole('button', { name: 'Pin' })).toHaveLength(3);
    expect(screen.getByRole('button', { name: 'Compare versions' })).toBeInTheDocument();
    for (const name of ['Save version', 'Hotfix', 'Rename', 'Roll back', 'Set as published']) {
      expect(screen.queryByRole('button', { name })).not.toBeInTheDocument();
    }
  });

  it('loads older versions with the keyset cursor and appends them', async () => {
    const replies: FakeReply[] = [
      {
        status: 200,
        body: {
          items: Array.from({ length: 50 }, (_, i) => version(120 - i)),
          nextBeforeVersion: 71,
        },
      },
      {
        status: 200,
        body: {
          items: Array.from({ length: 50 }, (_, i) => version(70 - i)),
          nextBeforeVersion: 21,
        },
      },
    ];
    stubApi({ [LIST]: () => replies.shift() ?? { status: 500 } });
    renderPanel(true);
    const user = await openPanel();
    await screen.findByRole('heading', { name: 'Version 120' });
    expect(screen.queryByRole('heading', { name: 'Version 70' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Load more' }));

    expect(await screen.findByRole('heading', { name: 'Version 70' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Version 120' })).toBeInTheDocument();
    expect(requestedUrls()).toContain(`${VERSIONS}?limit=50&beforeVersion=71`);
  });

  it('shows no Load more when the answer has no next cursor', async () => {
    stubApi({ [LIST]: THREE });
    renderPanel(true);
    await openPanel();

    await screen.findByRole('heading', { name: 'Version 1' });
    expect(screen.queryByRole('button', { name: 'Load more' })).not.toBeInTheDocument();
  });

  it('renders nothing for Product Video and sends no request', () => {
    const calls = stubApi({ [LIST]: THREE });
    const { container } = renderPanel(true, true);

    expect(container).toBeEmptyDOMElement();
    expect(calls).toHaveLength(0);
  });

  it('shows a labelled busy region while the list loads', async () => {
    stubApi({ [LIST]: () => new Promise<FakeReply>(() => {}) });
    renderPanel(true);
    await openPanel();

    const busy = await screen.findByRole('status', { name: '' });
    expect(busy).toHaveAttribute('aria-busy', 'true');
    expect(busy).toHaveTextContent('Loading versions');
  });

  it('shows an alert with Retry after a 500, and Retry sends the list request again', async () => {
    const calls = stubApi({ [LIST]: { status: 500, body: { status: 500 } } });
    renderPanel(true);
    const user = await openPanel();

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Something went wrong. Try again.');
    await user.click(screen.getByRole('button', { name: 'Retry' }));

    await vi.waitFor(() => expect(calls.filter((call) => call.method === 'GET')).toHaveLength(2));
  });

  it('shows the error block with a link back and no Retry after a 404', async () => {
    stubApi({ [LIST]: { status: 404, body: { status: 404, detail: 'Workflow not found' } } });
    renderPanel(true);
    await openPanel();

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('This workflow is no longer available.');
    expect(screen.queryByRole('button', { name: 'Retry' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to workflows' })).toHaveAttribute(
      'href',
      '/workflows',
    );
  });
});
