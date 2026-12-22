import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { stubBuilderApi, writes } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEPS = [{ id: 'a', type: 'echo', name: 'A' }];

describe('publish a draft', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  const open = () => {
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    return userEvent.setup();
  };
  const dialog = (name: string) => screen.findByRole('dialog', { name });

  it('sends only {"status":"published"} for a ready draft', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    await screen.findByText('Ready to run');

    await user.click(await screen.findByRole('button', { name: 'Publish' }));
    await user.click(
      within(await dialog('Publish this workflow?')).getByRole('button', { name: 'Publish' }),
    );

    await waitFor(() =>
      expect(writes(calls)).toEqual([
        { method: 'PATCH', path: '/api/v1/workflows/w1', body: { status: 'published' } },
      ]),
    );
    expect(await screen.findByRole('button', { name: 'Unpublish' })).toBeInTheDocument();
  });

  it('is aria-disabled with the fault count when the draft is not ready, and opens no dialog', async () => {
    const { calls } = stubBuilderApi({
      steps: STEPS,
      readiness: {
        ready: false,
        unavailableTypes: [],
        faults: [{ stepOrder: 1, stepId: 'a', kind: 'INCOMPLETE', message: 'is empty' }],
      },
    });
    const user = open();
    await screen.findByText('1 thing to fix');

    const publish = screen.getByRole('button', { name: 'Publish' });
    await user.click(publish);

    expect(publish).toHaveAttribute('aria-disabled', 'true');
    expect(publish).toHaveAccessibleDescription('1 thing to fix first');
    expect(screen.queryByRole('dialog', { name: 'Publish this workflow?' })).toBeNull();
    expect(writes(calls)).toEqual([]);
  });

  it('shows the cost line at 12 credits and none without a cost', async () => {
    stubBuilderApi({ steps: STEPS, estimatedCredits: 12 });
    const user = open();
    await screen.findByText('Ready to run');
    await user.click(await screen.findByRole('button', { name: 'Publish' }));

    expect(await screen.findByText('A run costs about 12 credits')).toBeInTheDocument();
  });

  it('shows no cost line when credits are off', async () => {
    stubBuilderApi({ steps: STEPS });
    const user = open();
    await screen.findByText('Ready to run');
    await user.click(await screen.findByRole('button', { name: 'Publish' }));
    await dialog('Publish this workflow?');

    expect(screen.queryByText(/A run costs about/)).toBeNull();
  });

  it('unpublishes a published workflow with {"status":"draft"} after a confirmation', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS, status: 'published' });
    const user = open();

    await user.click(await screen.findByRole('button', { name: 'Unpublish' }));
    expect(writes(calls)).toEqual([]);
    await user.click(
      within(await dialog('Unpublish this workflow?')).getByRole('button', { name: 'Unpublish' }),
    );

    await waitFor(() =>
      expect(writes(calls)).toEqual([
        { method: 'PATCH', path: '/api/v1/workflows/w1', body: { status: 'draft' } },
      ]),
    );
  });

  it('sends one request for two presses of Publish', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const { calls } = stubBuilderApi({
      steps: STEPS,
      override: (call) => (call.method === 'PATCH' ? gate.then(() => undefined) : undefined),
    });
    const user = open();
    await screen.findByText('Ready to run');
    await user.click(await screen.findByRole('button', { name: 'Publish' }));
    const confirm = within(await dialog('Publish this workflow?')).getByRole('button', {
      name: 'Publish',
    });

    // The request is still out when the second press lands.
    await user.dblClick(confirm);
    release();

    await waitFor(() => expect(screen.queryByRole('button', { name: 'Unpublish' })).not.toBeNull());
    expect(writes(calls)).toHaveLength(1);
  });

  async function openPublish(user: ReturnType<typeof userEvent.setup>) {
    await screen.findByText('Ready to run');
    await user.click(await screen.findByRole('button', { name: 'Publish' }));
    return dialog('Publish this workflow?');
  }

  it('names the visibility in words and the draft members will run when there is no saved version', async () => {
    stubBuilderApi({ steps: STEPS, visibility: 'public' });
    const user = open();

    const publish = await openPublish(user);

    expect(within(publish).getByText('Visibility: Public')).toBeInTheDocument();
    expect(
      within(publish).getByText('Members will run your draft as it is now.'),
    ).toBeInTheDocument();
  });

  it('names the saved version members will run when the workflow has one', async () => {
    // The owner's servedVersion is null; the number comes from the pointer's diff side.
    stubBuilderApi({ steps: STEPS, publishedVersionId: 'v2', pointerVersion: 2 });
    const user = open();

    const publish = await openPublish(user);

    expect(within(publish).getByText('Members will run version 2.')).toBeInTheDocument();
  });

  it('shows the cost line for a cost of 0', async () => {
    stubBuilderApi({ steps: STEPS, estimatedCredits: 0 });
    const user = open();

    const publish = await openPublish(user);

    expect(within(publish).getByText('A run costs about 0 credits')).toBeInTheDocument();
  });

  it('moves focus to the checklist from the reason of a blocked Publish', async () => {
    stubBuilderApi({
      steps: STEPS,
      readiness: {
        ready: false,
        unavailableTypes: [],
        faults: [{ stepOrder: 1, stepId: 'a', kind: 'INCOMPLETE', message: 'is empty' }],
      },
    });
    const user = open();
    await screen.findByText('1 thing to fix');

    await user.click(screen.getByRole('button', { name: 'Show what to fix' }));

    expect(screen.getByRole('region', { name: 'Ready to run?' })).toHaveFocus();
  });

  const STEP_PATH = '/api/v1/workflows/w1/steps/a';
  const WORKFLOW_PATH = '/api/v1/workflows/w1';

  async function typeThenPublish(user: ReturnType<typeof userEvent.setup>) {
    await screen.findByText('Ready to run');
    await user.click(await screen.findByRole('button', { name: 'Edit A' }));
    fireEvent.change(await screen.findByRole('textbox', { name: 'Name' }), {
      target: { value: 'Typed' },
    });
    await user.click(screen.getByRole('button', { name: 'Publish' }));
    await user.click(
      within(await dialog('Publish this workflow?')).getByRole('button', { name: 'Publish' }),
    );
  }

  it('sends no publish request until the pending step edit has been answered', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const { calls } = stubBuilderApi({
      steps: STEPS,
      override: (call) => (call.path === STEP_PATH ? gate.then(() => undefined) : undefined),
    });
    const user = open();

    await typeThenPublish(user);
    await waitFor(() => expect(writes(calls).map((call) => call.path)).toEqual([STEP_PATH]));
    // The edit is still out: the publish request must not have left.
    await new Promise((resolve) => setTimeout(resolve, 50));
    expect(writes(calls).map((call) => call.path)).toEqual([STEP_PATH]);

    release();

    await waitFor(() =>
      expect(writes(calls).map((call) => call.path)).toEqual([STEP_PATH, WORKFLOW_PATH]),
    );
    expect(writes(calls)[1]).toMatchObject({ body: { status: 'published' } });
  });

  it('sends no publish request and shows an alert when the pending step edit fails', async () => {
    const { calls } = stubBuilderApi({
      steps: STEPS,
      override: (call) =>
        call.path === STEP_PATH && call.method === 'PATCH'
          ? { status: 500, body: { status: 500 } }
          : undefined,
    });
    const user = open();

    await typeThenPublish(user);

    const message = await screen.findByText(
      'Your latest edit could not be saved, so nothing was published.',
    );
    expect(message.closest('[role="alert"]')).not.toBeNull();
    expect(writes(calls).filter((call) => call.path === WORKFLOW_PATH)).toEqual([]);
  });

  it('sends no publish request when the panel was closed with an edit whose save then fails', async () => {
    let fail: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      fail = resolve;
    });
    const { calls } = stubBuilderApi({
      steps: STEPS,
      override: (call) =>
        call.path === STEP_PATH && call.method === 'PATCH'
          ? gate.then(() => ({ status: 500, body: { status: 500 } }))
          : undefined,
    });
    const user = open();
    await screen.findByText('Ready to run');
    await user.click(await screen.findByRole('button', { name: 'Edit A' }));
    fireEvent.change(await screen.findByRole('textbox', { name: 'Name' }), {
      target: { value: 'Typed' },
    });
    // Closing the panel sends the pending text; nobody awaits that write, and the panel is gone.
    await user.click(screen.getByRole('button', { name: 'Close panel' }));
    await waitFor(() => expect(writes(calls).map((call) => call.path)).toEqual([STEP_PATH]));
    expect(screen.queryByRole('textbox', { name: 'Name' })).toBeNull();

    await user.click(screen.getByRole('button', { name: 'Publish' }));
    await user.click(
      within(await dialog('Publish this workflow?')).getByRole('button', { name: 'Publish' }),
    );
    fail();

    const message = await screen.findByText(
      'Your latest edit could not be saved, so nothing was published.',
    );
    // The step and the server's refusal are named inside the alert, so the owner knows what to redo.
    const alert = message.closest('[role="alert"]');
    expect(alert).not.toBeNull();
    expect(within(alert as HTMLElement).getByRole('list')).toHaveTextContent(
      'A: Could not reach the server. Your text is kept.',
    );
    expect(writes(calls).filter((call) => call.path === WORKFLOW_PATH)).toEqual([]);

    // The text is kept for real: reopening the step restores it, with the refusal.
    await user.click(within(await dialog('Publish this workflow?')).getByText('Cancel'));
    await user.click(await screen.findByRole('button', { name: 'Edit A' }));
    const restored = await screen.findByRole('textbox', { name: 'Name' });
    expect(restored).toHaveValue('Typed');
    expect(
      within(restored.closest('section') as HTMLElement).getByText(/Could not reach the server/),
    ).toBeInTheDocument();
  });

  describe('a failed edit left behind by a closed panel', () => {
    const TWO_STEPS = [
      { id: 'a', type: 'echo', name: 'A' },
      { id: 'b', type: 'echo', name: 'B' },
    ];

    /** Types "One" and saves it, then types "Two" and closes the panel while that save fails. */
    async function closeWithFailedEdit(user: ReturnType<typeof userEvent.setup>) {
      await screen.findByText('Ready to run');
      await user.click(await screen.findByRole('button', { name: 'Edit A' }));
      const name = await screen.findByRole('textbox', { name: 'Name' });
      fireEvent.change(name, { target: { value: 'One' } });
      await user.click(screen.getByRole('button', { name: 'Save now' }));
      await waitFor(() => expect(writes(stubCalls())).toHaveLength(1));
      fireEvent.change(name, { target: { value: 'Two' } });
      await user.click(screen.getByRole('button', { name: 'Close panel' }));
      await waitFor(() => expect(writes(stubCalls())).toHaveLength(2));
      await waitFor(() => expect(screen.queryByRole('textbox', { name: 'Name' })).toBeNull());
    }

    let stubCalls: () => Parameters<typeof writes>[0] = () => [];
    const stubFailingSecondEdit = () => {
      let patches = 0;
      const stub = stubBuilderApi({
        steps: TWO_STEPS,
        override: (call) => {
          if (call.path !== STEP_PATH || call.method !== 'PATCH') return undefined;
          patches += 1;
          return patches === 2 ? { status: 500, body: { status: 500 } } : undefined;
        },
      });
      stubCalls = () => stub.calls;
      return stub;
    };

    const confirmPublish = async (user: ReturnType<typeof userEvent.setup>) => {
      await user.click(screen.getByRole('button', { name: 'Publish' }));
      await user.click(
        within(await dialog('Publish this workflow?')).getByRole('button', { name: 'Publish' }),
      );
    };

    it('does not block publish once the step is deleted', async () => {
      const { calls } = stubFailingSecondEdit();
      const user = open();
      await closeWithFailedEdit(user);

      await user.click(await screen.findByRole('button', { name: 'Delete One' }));
      await user.click(
        within(screen.getByRole('dialog', { name: 'Delete this step?' })).getByRole('button', {
          name: 'Delete',
        }),
      );
      await waitFor(() =>
        expect(writes(calls).map((call) => call.method)).toEqual(['PATCH', 'PATCH', 'DELETE']),
      );
      await confirmPublish(user);

      await waitFor(() =>
        expect(writes(calls).at(-1)).toMatchObject({ path: WORKFLOW_PATH, method: 'PATCH' }),
      );
    });

    it('does not block publish once an undo of an earlier edit is taken', async () => {
      const { calls } = stubFailingSecondEdit();
      const user = open();
      await closeWithFailedEdit(user);

      await user.click(screen.getByRole('button', { name: 'Undo' }));
      await waitFor(() => expect(writes(calls)).toHaveLength(3));
      await confirmPublish(user);

      await waitFor(() =>
        expect(writes(calls).at(-1)).toMatchObject({ path: WORKFLOW_PATH, method: 'PATCH' }),
      );
    });
  });

  it('says it is checking while the version a member runs is still being read', async () => {
    stubBuilderApi({
      steps: STEPS,
      publishedVersionId: 'v2',
      override: (call) =>
        call.path === '/api/v1/workflows/w1/diff' ? new Promise(() => undefined) : undefined,
    });
    const user = open();

    const publish = await openPublish(user);

    expect(within(publish).getByText('Checking which version members run…')).toBeInTheDocument();
    expect(within(publish).queryByText('Members will run the saved version.')).toBeNull();
  });

  it('sends the text typed during an autosave after the panel closed, and publish waits for it', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    let patches = 0;
    const { calls } = stubBuilderApi({
      steps: STEPS,
      override: (call) => {
        if (call.path !== STEP_PATH || call.method !== 'PATCH') return undefined;
        patches += 1;
        return patches === 1 ? gate.then(() => undefined) : undefined;
      },
    });
    const user = open();
    await screen.findByText('Ready to run');
    await user.click(await screen.findByRole('button', { name: 'Edit A' }));
    const name = await screen.findByRole('textbox', { name: 'Name' });
    fireEvent.change(name, { target: { value: 'One' } });
    // The autosave of "One" goes out and stays in flight.
    await waitFor(() => expect(patches).toBe(1), { timeout: 4000 });
    fireEvent.change(name, { target: { value: 'Two' } });
    await user.click(screen.getByRole('button', { name: 'Close panel' }));
    expect(screen.queryByRole('textbox', { name: 'Name' })).toBeNull();

    await user.click(screen.getByRole('button', { name: 'Publish' }));
    await user.click(
      within(await dialog('Publish this workflow?')).getByRole('button', { name: 'Publish' }),
    );
    release();

    await waitFor(() =>
      expect(writes(calls).map((call) => [call.path, call.body])).toEqual([
        [STEP_PATH, { name: 'One' }],
        [STEP_PATH, { name: 'Two' }],
        [WORKFLOW_PATH, { status: 'published' }],
      ]),
    );
  });

  it('says the saved version when the number of the pointed version cannot be read', async () => {
    stubBuilderApi({
      steps: STEPS,
      publishedVersionId: 'v2',
      override: (call) =>
        call.path === '/api/v1/workflows/w1/diff'
          ? { status: 500, body: { status: 500 } }
          : undefined,
    });
    const user = open();

    const publish = await openPublish(user);

    expect(within(publish).getByText('Members will run the saved version.')).toBeInTheDocument();
    expect(within(publish).queryByText(/your draft as it is now/)).toBeNull();
  });
});

describe('publish dialog cost', () => {
  const TWO_STEPS = [
    { id: 'a', type: 'echo', name: 'A' },
    { id: 'b', type: 'echo', name: 'B' },
  ];
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  async function openDialog() {
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    const user = userEvent.setup();
    await screen.findByText('Ready to run');
    await user.click(await screen.findByRole('button', { name: 'Publish' }));
    return screen.findByRole('dialog', { name: 'Publish this workflow?' });
  }

  it('costs the same number the builder total shows', async () => {
    stubBuilderApi({ steps: TWO_STEPS, estimate: () => [10, 13] });
    const dialog = await openDialog();

    expect(await screen.findByText('Estimate per run: about 23 credits')).toBeInTheDocument();
    expect(await within(dialog).findByText('A run costs about 23 credits')).toBeInTheDocument();
  });

  it('reads as a lower bound when a step has no price', async () => {
    stubBuilderApi({ steps: TWO_STEPS, estimate: () => [22, null] });
    const dialog = await openDialog();

    expect(
      await within(dialog).findByText(
        'Estimate per run, in credits: at least 22 + 1 step with no price yet',
      ),
    ).toBeInTheDocument();
    expect(within(dialog).queryByText('A run costs about 22 credits')).toBeNull();
  });
});
