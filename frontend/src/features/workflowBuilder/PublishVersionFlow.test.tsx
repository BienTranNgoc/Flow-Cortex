import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { stubBuilderApi, writes, type BuilderApiOptions } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const VERSIONS_PATH = '/api/v1/workflows/w1/versions';
const MOVE_PATH = '/api/v1/workflows/w1/published-version';
const WORKFLOW_PATH = '/api/v1/workflows/w1';
const STEPS = [{ id: 'a', type: 'echo', name: 'A' }];
const REPUBLISH: BuilderApiOptions = {
  steps: STEPS,
  visibility: 'public',
  publishedVersionId: 'v2',
  pointerVersion: 2,
  draftChanges: 2,
  savedVersion: { version: 3, id: 'v3' },
};

describe('publish a new version', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  const openPublish = async (options: BuilderApiOptions) => {
    const api = stubBuilderApi(options);
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    const user = userEvent.setup();
    await screen.findByText('Ready to run');
    await user.click(await screen.findByRole('button', { name: 'Publish' }));
    const dialog = await screen.findByRole('dialog', { name: 'Publish this workflow?' });
    return { ...api, user, dialog };
  };
  const kinds = (calls: Parameters<typeof writes>[0]) =>
    writes(calls).map((call) => `${call.method} ${call.path}`);

  it('offers both options for a republish and names version 2 in the first', async () => {
    const { dialog } = await openPublish(REPUBLISH);

    expect(
      await within(dialog).findByRole('button', { name: 'Publish version 2 as saved' }),
    ).toBeInTheDocument();
    expect(
      within(dialog).getByRole('button', { name: 'Save current draft and publish it' }),
    ).toBeInTheDocument();
  });

  it('offers only Publish when the draft matches the pointed version', async () => {
    const { dialog } = await openPublish({ ...REPUBLISH, draftChanges: 0 });

    expect(await within(dialog).findByText('Members will run version 2.')).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Publish' })).toBeInTheDocument();
    expect(within(dialog).queryByRole('button', { name: /Save current draft/ })).toBeNull();
  });

  it('publishes version 2 as saved with the status change only', async () => {
    const { calls, user, dialog } = await openPublish(REPUBLISH);

    await user.click(
      await within(dialog).findByRole('button', { name: 'Publish version 2 as saved' }),
    );

    await waitFor(() =>
      expect(writes(calls)).toEqual([
        { method: 'PATCH', path: WORKFLOW_PATH, body: { status: 'published' } },
      ]),
    );
  });

  it('saves, then moves the pointer, then publishes, in that order', async () => {
    const { calls, user, dialog } = await openPublish(REPUBLISH);

    await user.click(
      await within(dialog).findByRole('button', { name: 'Save current draft and publish it' }),
    );

    await waitFor(() =>
      expect(kinds(calls)).toEqual([
        `POST ${VERSIONS_PATH}`,
        `PATCH ${MOVE_PATH}`,
        `PATCH ${WORKFLOW_PATH}`,
      ]),
    );
    expect(writes(calls)[1]?.body).toEqual({ versionId: 'v3' });
    expect(
      await screen.findByText('Members run version 3, same as your draft'),
    ).toBeInTheDocument();
  });

  it('says the version is saved but not published when the move fails, and Retry sends only the move', async () => {
    let moves = 0;
    const { calls, user, dialog } = await openPublish({
      ...REPUBLISH,
      override: (call) => {
        if (call.path !== MOVE_PATH) return undefined;
        moves += 1;
        return moves === 1 ? { status: 500, body: { status: 500 } } : undefined;
      },
    });

    await user.click(
      await within(dialog).findByRole('button', { name: 'Save current draft and publish it' }),
    );

    expect(
      await within(dialog).findByText('Version 3 is saved but not published.'),
    ).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Retry' }));

    await waitFor(() =>
      expect(kinds(calls)).toEqual([
        `POST ${VERSIONS_PATH}`,
        `PATCH ${MOVE_PATH}`,
        `PATCH ${MOVE_PATH}`,
        `PATCH ${WORKFLOW_PATH}`,
      ]),
    );
  });

  it('moves to the version a deduplicated save returned', async () => {
    const { calls, user, dialog } = await openPublish({
      ...REPUBLISH,
      savedVersion: { version: 3, id: 'v3', deduplicated: true },
    });

    await user.click(
      await within(dialog).findByRole('button', { name: 'Save current draft and publish it' }),
    );

    await waitFor(() => expect(kinds(calls)).toHaveLength(3));
    expect(writes(calls)[1]?.body).toEqual({ versionId: 'v3' });
  });
});
