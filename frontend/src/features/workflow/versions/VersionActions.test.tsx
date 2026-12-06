import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type FakeReply } from '../../../test/fakeApi';
import { RenameControl } from './VersionActions';
import { version, VERSIONS, workflow } from './versionsFixtures';
import { VersionsPanel } from './VersionsPanel';

const LIST = `GET ${VERSIONS}`;
const SAVE = `POST ${VERSIONS}`;
const noop = () => {};

const page = (...numbers: number[]): FakeReply => ({
  status: 200,
  body: { items: numbers.map((n) => version(n)), nextBeforeVersion: null },
});

async function openOwnerPanel() {
  renderRoute('/', '/', <VersionsPanel workflow={workflow(true)} productVideo={false} />);
  const user = userEvent.setup();
  await user.click(screen.getByRole('button', { name: 'Versions' }));
  return user;
}

describe('owner version actions', () => {
  it('saves with the changelog on 201 and shows the new version at the top', async () => {
    const lists = [page(2, 1), page(3, 2, 1)];
    const calls = stubApi({
      [LIST]: () => lists.shift() ?? { status: 500 },
      [SAVE]: { status: 201, body: { version: version(3), deduplicated: false } },
    });
    const user = await openOwnerPanel();
    await screen.findByRole('heading', { name: 'Version 2' });

    await user.type(screen.getByLabelText('Changelog (optional)'), 'Before holiday edit');
    await user.click(screen.getByRole('button', { name: 'Save version' }));

    const top = await screen.findByRole('heading', { name: 'Version 3' });
    expect(top.closest('ol')?.querySelector('h4')).toBe(top);
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({
      changelog: 'Before holiday edit',
    });
    expect(screen.queryByText('Nothing changed since the last version.')).not.toBeInTheDocument();
  });

  it('says nothing changed on 200 deduplicated and keeps the rows', async () => {
    stubApi({
      [LIST]: page(2, 1),
      [SAVE]: { status: 200, body: { version: version(2), deduplicated: true } },
    });
    const user = await openOwnerPanel();
    await screen.findByRole('heading', { name: 'Version 2' });

    await user.click(screen.getByRole('button', { name: 'Save version' }));

    expect(await screen.findByText('Nothing changed since the last version.')).toBeInTheDocument();
    expect(screen.getAllByRole('heading', { level: 4 })).toHaveLength(2);
  });

  it('blocks the request when the changelog is 201 characters and unblocks at 200', async () => {
    const calls = stubApi({ [LIST]: page(1) });
    const user = await openOwnerPanel();
    await screen.findByRole('heading', { name: 'Version 1' });
    const input = screen.getByLabelText('Changelog (optional)');

    await user.click(input);
    await user.paste('x'.repeat(201));
    const save = screen.getByRole('button', { name: 'Save version' });

    expect(screen.getByText('201 of 200 characters')).toBeInTheDocument();
    expect(screen.getByText('At most 200 characters.')).toBeInTheDocument();
    expect(save).toBeDisabled();
    await user.click(save);
    expect(calls.filter((call) => call.method === 'POST')).toHaveLength(0);

    await user.type(input, '{Backspace}');
    expect(save).toBeEnabled();
  });

  it('offers Rename on saved and hotfix versions only', () => {
    const shown = (['manual', 'publish', 'rollback', 'hotfix'] as const).filter((source) => {
      const { unmount } = renderRoute(
        '/',
        '/',
        <RenameControl
          workflowId="w1"
          version={version(1, { source })}
          onNotice={noop}
          onProblem={noop}
        />,
      );
      const present = screen.queryByRole('button', { name: 'Rename' }) !== null;
      unmount();
      return present;
    });

    expect(shown).toEqual(['manual', 'hotfix']);
  });

  it('sends the version id, not its number, when setting a version as published', async () => {
    const calls = stubApi({
      [LIST]: page(3, 2),
      'PATCH /api/v1/workflows/w1/published-version': { status: 200, body: workflow(true) },
    });
    const user = await openOwnerPanel();
    const row = (await screen.findByRole('heading', { name: 'Version 3' })).closest(
      'li',
    ) as HTMLElement;

    await user.click(within(row).getByRole('button', { name: 'Set as published' }));

    await vi.waitFor(() =>
      expect(calls.find((call) => call.method === 'PATCH')?.body).toEqual({ versionId: 'v-3' }),
    );
  });
});
