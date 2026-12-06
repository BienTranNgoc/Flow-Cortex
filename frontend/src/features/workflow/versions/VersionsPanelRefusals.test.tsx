import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type FakeReply } from '../../../test/fakeApi';
import { stubModalDialog } from '../../../test/modalDialog';
import { version, VERSIONS, workflow } from './versionsFixtures';
import { VersionsPanel } from './VersionsPanel';

const LIST = `GET ${VERSIONS}`;
const ONE: FakeReply = {
  status: 200,
  body: { items: [version(2), version(1)], nextBeforeVersion: null },
};

async function openOwnerPanel() {
  const { queryClient } = renderRoute(
    '/',
    '/',
    <VersionsPanel workflow={workflow(true)} productVideo={false} />,
  );
  const user = userEvent.setup();
  await user.click(screen.getByRole('button', { name: 'Versions' }));
  await screen.findByRole('heading', { name: 'Version 2' });
  return { user, queryClient };
}

describe('VersionsPanel refusals', () => {
  it('names a lost ownership and marks the workflow stale on a 403', async () => {
    stubApi({
      [LIST]: ONE,
      [`POST ${VERSIONS}`]: { status: 403, body: { status: 403, detail: 'x' } },
    });
    const { user, queryClient } = await openOwnerPanel();
    const stale = vi.spyOn(queryClient, 'invalidateQueries');

    await user.click(screen.getByRole('button', { name: 'Save version' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Only the owner can change this workflow.',
    );
    expect(stale).toHaveBeenCalledWith({ queryKey: ['workflows', 'w1'], exact: true });
  });

  it('removes the panel and keeps the alert on a 409 of a built-in workflow', async () => {
    stubApi({
      [LIST]: ONE,
      [`POST ${VERSIONS}`]: { status: 409, body: { status: 409, detail: 'x' } },
    });
    const { user } = await openOwnerPanel();

    await user.click(screen.getByRole('button', { name: 'Save version' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'This is a built-in workflow and cannot be changed.',
    );
    expect(screen.queryByRole('button', { name: 'Versions' })).not.toBeInTheDocument();
  });

  it('refetches the list and says the version is gone when a rollback answers 404', async () => {
    const restore = stubModalDialog();
    const calls = stubApi({
      [LIST]: ONE,
      [`POST ${VERSIONS}/1/rollback`]: { status: 404, body: { status: 404, detail: 'x' } },
    });
    const { user } = await openOwnerPanel();
    const row = screen.getByRole('heading', { name: 'Version 1' }).closest('li') as HTMLElement;

    await user.click(within(row).getByRole('button', { name: 'Roll back' }));
    const dialog = await screen.findByRole('dialog');
    await user.click(within(dialog).getByRole('button', { name: 'Roll back' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('That version no longer exists.');
    await vi.waitFor(() => expect(calls.filter((call) => call.method === 'GET')).toHaveLength(2));
    restore();
  });

  it('shows the 200-character message under the hotfix note when the server names errors.note', async () => {
    stubApi({
      [LIST]: ONE,
      'POST /api/v1/workflows/w1/hotfix': {
        status: 400,
        body: { status: 400, errors: { note: 'x' } },
      },
    });
    const { user } = await openOwnerPanel();

    await user.type(screen.getByLabelText('Hotfix note (optional)'), 'urgent');
    await user.click(screen.getByRole('button', { name: 'Hotfix' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('At most 200 characters.');
    expect(alert.closest('.wf-versions__field')).toContainElement(
      screen.getByLabelText('Hotfix note (optional)'),
    );
    expect(screen.getAllByRole('alert')).toHaveLength(1);
  });
});
