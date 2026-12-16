import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import builderApiSource from './builderApi.ts?raw';
import builderPageSource from './WorkflowBuilderPage.tsx?raw';
import { stubBuilderApi, writes, type BuilderApiOptions } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEP_PATH = '/api/v1/workflows/w1/steps/a';
const VERSIONS_PATH = '/api/v1/workflows/w1/versions';
const STEPS = [{ id: 'a', type: 'echo', name: 'A' }];

describe('save a version', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  const open = async (options: BuilderApiOptions = {}) => {
    const api = stubBuilderApi({ steps: STEPS, ...options });
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    const user = userEvent.setup();
    await screen.findByText('Ready to run');
    await user.click(screen.getByRole('button', { name: 'Save version' }));
    const dialog = await screen.findByRole('dialog', { name: 'Save a version' });
    return { ...api, user, dialog };
  };

  it('sends the changelog and announces the version it made', async () => {
    const { calls, user, dialog } = await open({ savedVersion: { version: 3 } });

    await user.type(within(dialog).getByRole('textbox'), 'added voice');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));

    expect(await within(dialog).findByText('Saved as version 3')).toBeInTheDocument();
    expect(writes(calls)).toEqual([
      { method: 'POST', path: VERSIONS_PATH, body: { changelog: 'added voice' } },
    ]);
  });

  it('says nothing changed when the answer is deduplicated', async () => {
    const { user, dialog } = await open({ savedVersion: { version: 3, deduplicated: true } });

    await user.click(within(dialog).getByRole('button', { name: 'Save' }));

    expect(await within(dialog).findByText('No changes since version 3')).toBeInTheDocument();
  });

  it('stops the changelog at 200 characters and shows the count', async () => {
    const { user, dialog } = await open();
    const field = within(dialog).getByRole('textbox');

    await user.click(field);
    await user.paste('x'.repeat(201));

    expect(field).toHaveValue('x'.repeat(200));
    expect(within(dialog).getByText('200 of 200 characters')).toBeInTheDocument();
  });

  it('sends a step edit before the version, and no version when that edit is refused', async () => {
    // Open the panel first, type, then save the version while the edit is still unsent.
    let patches = 0;
    const api = stubBuilderApi({
      steps: STEPS,
      override: (call) => {
        if (call.path !== STEP_PATH || call.method !== 'PATCH') return undefined;
        patches += 1;
        return patches === 1 ? undefined : { status: 400, body: { status: 400 } };
      },
    });
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    const user = userEvent.setup();
    await screen.findByText('Ready to run');
    await user.click(await screen.findByRole('button', { name: 'Edit A' }));
    fireEvent.change(await screen.findByRole('textbox', { name: 'Name' }), {
      target: { value: 'Typed' },
    });
    await user.click(screen.getByRole('button', { name: 'Save version' }));
    const dialog = await screen.findByRole('dialog', { name: 'Save a version' });
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));

    await waitFor(() =>
      expect(writes(api.calls).map((call) => [call.method, call.path])).toEqual([
        ['PATCH', STEP_PATH],
        ['POST', VERSIONS_PATH],
      ]),
    );

    // The next edit is refused: the version must not be saved on top of it.
    await user.click(within(dialog).getByRole('button', { name: 'Close' }));
    fireEvent.change(screen.getByRole('textbox', { name: 'Name' }), { target: { value: 'More' } });
    await user.click(screen.getByRole('button', { name: 'Save version' }));
    await user.click(
      within(await screen.findByRole('dialog', { name: 'Save a version' })).getByRole('button', {
        name: 'Save',
      }),
    );

    expect(
      await screen.findByText('Your latest edit could not be saved, so no version was saved.'),
    ).toBeInTheDocument();
    expect(writes(api.calls).filter((call) => call.method === 'POST')).toHaveLength(1);
    const list = screen.getByRole('list', { name: 'Edits that were not saved' });
    expect(within(list).getByText('Typed: Could not do that.')).toBeInTheDocument();
  });

  it('shows a busy label on the Save button while the version is being saved', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const { user, dialog } = await open({
      override: async (call) => {
        if (call.path === VERSIONS_PATH && call.method === 'POST') await gate;
        return undefined;
      },
    });

    await user.click(within(dialog).getByRole('button', { name: 'Save' }));

    expect(await within(dialog).findByRole('button', { name: 'Saving…' })).toBeInTheDocument();
    release();
    expect(await within(dialog).findByRole('button', { name: 'Save' })).toBeInTheDocument();
  });

  it('defines no version call of its own in the builder', () => {
    expect(builderApiSource).not.toMatch(/saveWorkflowVersion|setPublishedWorkflowVersion/);
    expect(builderPageSource).not.toMatch(/saveWorkflowVersion|setPublishedWorkflowVersion/);
  });
});
