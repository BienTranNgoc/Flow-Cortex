import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { problem, stubBuilderApi, WORKFLOW_PATH, writes } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

function open() {
  return renderRoute(
    '/workflows/:id/edit',
    '/workflows/w1/edit',
    <WorkflowBuilderPage />,
    <Route path="/workflows" element={<p>The list</p>} />,
  );
}

const nameField = () => screen.getByRole('textbox', { name: 'Workflow name' });

async function startRename() {
  const user = userEvent.setup();
  await user.click(await screen.findByRole('button', { name: 'Rename' }));
  return user;
}

describe('workflow rename and delete', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  it('sends only the name when the owner renames the workflow', async () => {
    const { calls } = stubBuilderApi();
    open();
    const user = await startRename();

    await user.clear(nameField());
    await user.type(nameField(), 'Caption clips v2');
    await user.keyboard('{Enter}');

    expect(await screen.findByRole('heading', { name: 'Caption clips v2' })).toBeVisible();
    expect(writes(calls).map(({ method, body }) => [method, body])).toEqual([
      ['PATCH', { name: 'Caption clips v2' }],
    ]);
  });

  it('sends the rename only after a step write already in flight has answered', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const { calls } = stubBuilderApi({
      steps: [
        { id: 'a', name: 'A' },
        { id: 'b', name: 'B' },
      ],
      override: async (call) => {
        if (call.method === 'PUT') await gate;
        return undefined;
      },
    });
    open();
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Move up B' }));
    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    await user.click(screen.getByRole('button', { name: 'Rename' }));
    await user.clear(nameField());
    await user.type(nameField(), 'Later{Enter}');
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(writes(calls).map((call) => call.method)).toEqual(['PUT']);

    release();

    expect(await screen.findByRole('heading', { name: 'Later' })).toBeVisible();
    expect(writes(calls).map((call) => call.method)).toEqual(['PUT', 'PATCH']);
  });

  it('sends nothing when the name is unchanged', async () => {
    const { calls } = stubBuilderApi();
    open();
    const user = await startRename();

    await user.keyboard('{Enter}');

    expect(writes(calls)).toHaveLength(0);
    expect(await screen.findByRole('button', { name: 'Rename' })).toHaveFocus();
  });

  it('refuses a blank name on the client', async () => {
    const { calls } = stubBuilderApi();
    open();
    const user = await startRename();

    await user.clear(nameField());
    await user.type(nameField(), '   ');
    await user.keyboard('{Enter}');

    expect(writes(calls)).toHaveLength(0);
    expect(nameField()).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByText('Enter a name.')).toBeInTheDocument();
  });

  it('deletes after confirmation and lands on the list', async () => {
    const { calls } = stubBuilderApi();
    open();
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Delete workflow' }));
    const dialog = screen.getByRole('dialog', { name: 'Delete this workflow?' });
    expect(within(dialog).getByText(/"Caption clips" will be deleted/)).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Delete' }));

    expect(await screen.findByText('The list')).toBeInTheDocument();
    expect(writes(calls).map(({ method, path }) => [method, path])).toEqual([
      ['DELETE', WORKFLOW_PATH],
    ]);
  });

  it('says the workflow moves to the Trash while the Trash is on', async () => {
    stubBuilderApi({
      override: (call) =>
        call.path === '/api/v1/features' ? { status: 200, body: { trash: true } } : undefined,
    });
    open();
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Delete workflow' }));

    expect(await screen.findByText(/"Caption clips" will move to the Trash/)).toBeInTheDocument();
  });

  it('lands on the list even when the workflow was already deleted', async () => {
    stubBuilderApi({
      override: (call) =>
        call.method === 'DELETE' && call.path === WORKFLOW_PATH ? problem(404) : undefined,
    });
    open();
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Delete workflow' }));
    await user.click(
      within(screen.getByRole('dialog', { name: 'Delete this workflow?' })).getByRole('button', {
        name: 'Delete',
      }),
    );

    expect(await screen.findByText('The list')).toBeInTheDocument();
  });

  it('returns focus to Delete when the confirmation is cancelled', async () => {
    const { calls } = stubBuilderApi();
    open();
    const user = userEvent.setup();
    const button = await screen.findByRole('button', { name: 'Delete workflow' });

    await user.click(button);
    await user.click(screen.getByRole('button', { name: 'Cancel' }));

    await waitFor(() => expect(button).toHaveFocus());
    expect(writes(calls)).toHaveLength(0);
  });
});
