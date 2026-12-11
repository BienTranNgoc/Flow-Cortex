import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { stubBuilderApi, writes } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEP_PATH = '/api/v1/workflows/w1/steps/a';
const WORKFLOW_PATH = '/api/v1/workflows/w1';
const STEPS = [{ id: 'a', type: 'echo', name: 'A' }];

describe('text no write has carried', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
    window.sessionStorage.clear();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
    window.sessionStorage.clear();
  });

  it('restores the kept text and still blocks publish after leaving the builder and coming back', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const first = renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    const user = userEvent.setup();
    await openPanel(user);
    fireEvent.change(await screen.findByRole('textbox', { name: 'Settings (JSON)' }), {
      target: { value: '{bad' },
    });
    await user.click(screen.getByRole('button', { name: 'Close panel' }));

    // In-app navigation unmounts the whole page.
    first.unmount();
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    await openPanel(user);
    expect(await screen.findByRole('textbox', { name: 'Settings (JSON)' })).toHaveValue('{bad');
    await user.click(screen.getByRole('button', { name: 'Close panel' }));
    const dialog = await tryPublish(user);

    expect(
      await within(dialog).findByText(
        'Your latest edit could not be saved, so nothing was published.',
      ),
    ).toBeInTheDocument();
    expect(writes(calls)).toEqual([]);
  });

  it('drops a kept draft of a step the server no longer has', async () => {
    window.sessionStorage.setItem(
      'wb-unsaved-drafts:w1',
      JSON.stringify([['gone', { values: { name: 'Lost' }, refusal: null, label: 'Gone' }]]),
    );
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    await screen.findByText('Ready to run');

    await tryPublish(user);

    await waitFor(() =>
      expect(writes(calls).at(-1)).toMatchObject({ path: WORKFLOW_PATH, method: 'PATCH' }),
    );
    expect(window.sessionStorage.getItem('wb-unsaved-drafts:w1')).toBeNull();
  });

  const open = () => {
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    return userEvent.setup();
  };
  const openPanel = async (user: ReturnType<typeof userEvent.setup>) => {
    await screen.findByText('Ready to run');
    await user.click(await screen.findByRole('button', { name: 'Edit A' }));
  };
  const tryPublish = async (user: ReturnType<typeof userEvent.setup>) => {
    await user.click(screen.getByRole('button', { name: 'Publish' }));
    const dialog = await screen.findByRole('dialog', { name: 'Publish this workflow?' });
    await user.click(within(dialog).getByRole('button', { name: 'Publish' }));
    return dialog;
  };

  it('keeps an invalid settings text when the panel closes, names it on publish and restores it', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    await openPanel(user);
    fireEvent.change(await screen.findByRole('textbox', { name: 'Settings (JSON)' }), {
      target: { value: '{bad' },
    });
    await user.click(screen.getByRole('button', { name: 'Close panel' }));
    expect(screen.queryByRole('textbox', { name: 'Settings (JSON)' })).toBeNull();

    const dialog = await tryPublish(user);

    const alert = (
      await within(dialog).findByText(
        'Your latest edit could not be saved, so nothing was published.',
      )
    ).closest('[role="alert"]') as HTMLElement;
    expect(within(alert).getByRole('list')).toHaveTextContent(
      'A: The settings text is not valid, so it was not sent. Open the step to fix it.',
    );
    expect(writes(calls)).toEqual([]);

    await user.click(within(dialog).getByText('Cancel'));
    await user.click(await screen.findByRole('button', { name: 'Edit A' }));
    expect(await screen.findByRole('textbox', { name: 'Settings (JSON)' })).toHaveValue('{bad');
  });

  it('asks the browser to confirm leaving while a closed panel holds text no write carried', async () => {
    stubBuilderApi({ steps: STEPS });
    const user = open();
    await openPanel(user);
    fireEvent.change(await screen.findByRole('textbox', { name: 'Settings (JSON)' }), {
      target: { value: '{bad' },
    });
    await user.click(screen.getByRole('button', { name: 'Close panel' }));

    const leave = new Event('beforeunload', { cancelable: true });
    await waitFor(() => {
      window.dispatchEvent(leave);
      expect(leave.defaultPrevented).toBe(true);
    });
  });

  it('lets publish through once the kept text is fixed and saved by reopening the step', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    await openPanel(user);
    fireEvent.change(await screen.findByRole('textbox', { name: 'Settings (JSON)' }), {
      target: { value: '{bad' },
    });
    await user.click(screen.getByRole('button', { name: 'Close panel' }));
    await user.click(await screen.findByRole('button', { name: 'Edit A' }));
    fireEvent.change(await screen.findByRole('textbox', { name: 'Settings (JSON)' }), {
      target: { value: '{"k":1}' },
    });
    await user.click(screen.getByRole('button', { name: 'Close panel' }));
    await waitFor(() => expect(writes(calls).map((call) => call.path)).toEqual([STEP_PATH]));

    await tryPublish(user);

    await waitFor(() =>
      expect(writes(calls).at(-1)).toMatchObject({ path: WORKFLOW_PATH, method: 'PATCH' }),
    );
  });

  it('undoes the follow-up of a closed panel back to what the write in flight saved', async () => {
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
    await openPanel(user);
    const name = await screen.findByRole('textbox', { name: 'Name' });
    fireEvent.change(name, { target: { value: 'One' } });
    await waitFor(() => expect(patches).toBe(1), { timeout: 4000 });
    fireEvent.change(name, { target: { value: 'Two' } });
    await user.click(screen.getByRole('button', { name: 'Close panel' }));
    release();
    await waitFor(() => expect(patches).toBe(2));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Undo' })).toBeEnabled());

    await user.click(screen.getByRole('button', { name: 'Undo' }));

    await waitFor(() => expect(patches).toBe(3));
    expect(writes(calls)[2]).toMatchObject({ body: { name: 'One' } });
  });

  it('keeps a failed name when a later write carries only the input reference', async () => {
    let patches = 0;
    const { calls } = stubBuilderApi({
      steps: STEPS,
      override: (call) => {
        if (call.path !== STEP_PATH || call.method !== 'PATCH') return undefined;
        patches += 1;
        return patches === 2 ? { status: 500, body: { status: 500 } } : undefined;
      },
    });
    const user = open();
    await openPanel(user);
    fireEvent.change(await screen.findByRole('combobox', { name: 'Input reference' }), {
      target: { value: '{input}' },
    });
    await user.click(screen.getByRole('button', { name: 'Save now' }));
    await waitFor(() => expect(patches).toBe(1));
    fireEvent.change(screen.getByRole('textbox', { name: 'Name' }), { target: { value: 'Two' } });
    await user.click(screen.getByRole('button', { name: 'Close panel' }));
    await waitFor(() => expect(patches).toBe(2));

    // Undoing the reference edit is a write that carries the input reference and nothing else.
    await user.click(screen.getByRole('button', { name: 'Undo' }));
    await waitFor(() => expect(patches).toBe(3));
    expect(writes(calls)[2]).toMatchObject({ body: { inputRef: '' } });
    await tryPublish(user);

    expect(
      await screen.findByText('Your latest edit could not be saved, so nothing was published.'),
    ).toBeInTheDocument();
    expect(writes(calls).filter((call) => call.path === WORKFLOW_PATH)).toEqual([]);
  });
});
