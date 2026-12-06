import { cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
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

  it('resumes at the failed step: after a good move and a failed status change, Retry sends only the status change', async () => {
    let statusPatches = 0;
    const { calls, user, dialog } = await openPublish({
      ...REPUBLISH,
      override: (call) => {
        if (call.path !== WORKFLOW_PATH || call.method !== 'PATCH') return undefined;
        statusPatches += 1;
        return statusPatches === 1 ? { status: 500, body: { status: 500 } } : undefined;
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
        `PATCH ${WORKFLOW_PATH}`,
        `PATCH ${WORKFLOW_PATH}`,
      ]),
    );
  });

  it('saves one version when the button is pressed twice at once', async () => {
    const { calls, user, dialog } = await openPublish(REPUBLISH);
    const button = await within(dialog).findByRole('button', {
      name: 'Save current draft and publish it',
    });

    await user.dblClick(button);

    await waitFor(() => expect(kinds(calls)).toHaveLength(3));
    expect(kinds(calls).filter((kind) => kind === `POST ${VERSIONS_PATH}`)).toHaveLength(1);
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

describe('publish a new version of a published workflow', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(async () => {
    // A closing panel sends its text on unmount; let that write answer while the stub is still there,
    // or its failure would be kept as a draft that the next test's page restores.
    cleanup();
    await new Promise((resolve) => setTimeout(resolve, 0));
    restoreDialog();
    vi.unstubAllGlobals();
  });

  const PUBLISHED: BuilderApiOptions = { ...REPUBLISH, status: 'published' };
  const openUnpublish = async (options: BuilderApiOptions) => {
    const api = stubBuilderApi(options);
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    const user = userEvent.setup();
    await screen.findByText('Ready to run');
    await user.click(await screen.findByRole('button', { name: 'Unpublish' }));
    const dialog = await screen.findByRole('dialog', { name: 'Unpublish this workflow?' });
    return { ...api, user, dialog };
  };
  const kinds = (calls: Parameters<typeof writes>[0]) =>
    writes(calls).map((call) => `${call.method} ${call.path}`);

  it('offers saving the draft next to Unpublish and moves the pointer without a status change', async () => {
    const { calls, state, user, dialog } = await openUnpublish(PUBLISHED);

    expect(
      await within(dialog).findByText(/Members run version 2\. Your draft has changes/),
    ).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Unpublish' })).toBeInTheDocument();
    await user.click(
      within(dialog).getByRole('button', { name: 'Save current draft and publish it' }),
    );

    await waitFor(() => expect(state.pointerId).toBe('v3'));
    expect(kinds(calls)).toEqual([`POST ${VERSIONS_PATH}`, `PATCH ${MOVE_PATH}`]);
    expect(writes(calls)[1]?.body).toEqual({ versionId: 'v3' });
  });

  it('offers only Unpublish when the draft matches the pointed version', async () => {
    const { dialog } = await openUnpublish({ ...PUBLISHED, draftChanges: 0 });

    await within(dialog).findByRole('button', { name: 'Unpublish' });
    expect(within(dialog).queryByRole('button', { name: /Save current draft/ })).toBeNull();
  });

  it('relabels only the button whose request is out', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const { user, dialog } = await openUnpublish({
      ...PUBLISHED,
      override: async (call) => {
        if (call.path === VERSIONS_PATH && call.method === 'POST') await gate;
        return undefined;
      },
    });

    await user.click(
      await within(dialog).findByRole('button', { name: 'Save current draft and publish it' }),
    );

    expect(await within(dialog).findByRole('button', { name: 'Publishing…' })).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Unpublish' })).toBeInTheDocument();
    release();
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  });

  it('shows Unpublishing on the Unpublish button and leaves the other one alone', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const { user, dialog } = await openUnpublish({
      ...PUBLISHED,
      override: async (call) => {
        if (call.path === WORKFLOW_PATH && call.method === 'PATCH') await gate;
        return undefined;
      },
    });
    await within(dialog).findByRole('button', { name: 'Save current draft and publish it' });

    await user.click(within(dialog).getByRole('button', { name: 'Unpublish' }));

    expect(
      await within(dialog).findByRole('button', { name: 'Unpublishing…' }),
    ).toBeInTheDocument();
    expect(
      within(dialog).getByRole('button', { name: 'Save current draft and publish it' }),
    ).toBeInTheDocument();
    release();
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  });

  it('offers saving the draft when only text still pending in the open panel differs', async () => {
    stubBuilderApi({ ...PUBLISHED, draftChanges: 0 });
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    const user = userEvent.setup();
    await screen.findByText('Ready to run');
    await user.click(await screen.findByRole('button', { name: 'Edit A' }));
    fireEvent.change(await screen.findByRole('textbox', { name: 'Name' }), {
      target: { value: 'Typed' },
    });

    await user.click(screen.getByRole('button', { name: 'Unpublish' }));
    const dialog = await screen.findByRole('dialog', { name: 'Unpublish this workflow?' });

    expect(
      await within(dialog).findByRole('button', { name: 'Save current draft and publish it' }),
    ).toBeInTheDocument();
  });

  it('keeps members on the older version when the move fails, and Retry repeats only the move', async () => {
    let moves = 0;
    const { calls, state, user, dialog } = await openUnpublish({
      ...PUBLISHED,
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
    expect(state.pointerId).toBe('v2');
    await user.click(within(dialog).getByRole('button', { name: 'Retry' }));

    await waitFor(() => expect(state.pointerId).toBe('v3'));
    expect(kinds(calls)).toEqual([
      `POST ${VERSIONS_PATH}`,
      `PATCH ${MOVE_PATH}`,
      `PATCH ${MOVE_PATH}`,
    ]);
  });
});
