import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { problem, stubBuilderApi, WORKFLOW_PATH, writes } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEPS = [
  { id: 'a', type: 'echo', name: 'Say hi' },
  { id: 'b', type: 'translate' },
  { id: 'c', type: 'echo', name: 'Done' },
];

function open() {
  return renderRoute(
    '/workflows/:id/edit',
    '/workflows/w1/edit',
    <WorkflowBuilderPage />,
    <Route path="/workflows" element={<p>The list</p>} />,
  );
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('WorkflowBuilderPage', () => {
  it('shows a busy region while the workflow loads', async () => {
    stubBuilderApi({ steps: STEPS });
    open();

    const region = screen.getByRole('status');
    expect(region).toHaveAttribute('aria-busy', 'true');
    expect(within(region).getByText('Loading the workflow')).toBeInTheDocument();
    expect(await screen.findByRole('heading', { level: 1 })).toBeInTheDocument();
  });

  it('shows the heading and a row for each step to the owner', async () => {
    stubBuilderApi({ name: 'Caption clips', steps: STEPS });
    open();

    expect(await screen.findByRole('heading', { name: 'Caption clips', level: 1 })).toBeVisible();
    const rows = within(screen.getByRole('list')).getAllByRole('listitem');
    expect(rows).toHaveLength(3);
    expect(within(rows[0] as HTMLElement).getByText('Say hi')).toBeInTheDocument();
  });

  it('says the workflow is gone on a 404 and links to the list', async () => {
    stubBuilderApi({
      override: (call) => (call.path === WORKFLOW_PATH ? problem(404) : undefined),
    });
    open();

    expect(
      await screen.findByText('This workflow does not exist or was deleted.'),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to workflows' })).toHaveAttribute(
      'href',
      '/workflows',
    );
    expect(screen.queryByRole('button', { name: 'Rename' })).not.toBeInTheDocument();
  });

  it('tells another member only the owner can edit, and sends no write', async () => {
    const { calls } = stubBuilderApi({ owned: false, steps: STEPS });
    open();

    expect(await screen.findByText('Only the owner can edit this workflow.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open the workflow page' })).toHaveAttribute(
      'href',
      '/workflows/w1',
    );
    expect(calls).toHaveLength(1);
    expect(writes(calls)).toHaveLength(0);
  });

  it('refuses an admin who does not own the workflow the same way', async () => {
    stubBuilderApi({ owned: false, steps: STEPS });
    open();

    await screen.findByText('Only the owner can edit this workflow.');
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
    expect(screen.queryByRole('list')).not.toBeInTheDocument();
  });

  it('shows an error with Retry on a 500 and loads on Retry', async () => {
    let failing = true;
    stubBuilderApi({
      steps: STEPS,
      override: (call) =>
        failing && call.path === WORKFLOW_PATH ? problem(500, { detail: 'boom' }) : undefined,
    });
    open();

    expect(await screen.findByRole('alert')).toHaveTextContent('Could not load this workflow.');
    failing = false;
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByRole('heading', { name: 'Caption clips', level: 1 })).toBeVisible();
  });
});

describe('WorkflowBuilderPage: add and configure without JSON', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
  });

  it('adds connector.call through the dialog, then sets its method in the panel form', async () => {
    const { calls } = stubBuilderApi({ steps: [{ id: 'a', type: 'echo', name: 'Say hi' }] });
    open();
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Add step' }));
    const palette = screen.getByRole('dialog', { name: 'Add a step' });
    await user.click(await within(palette).findByRole('button', { name: 'Call a connector' }));

    // A type with required fields is not added yet: the dialog asks for them first.
    expect(writes(calls)).toHaveLength(0);
    const dialog = await screen.findByRole('dialog', { name: 'Add step: Call a connector' });
    await user.type(within(dialog).getByRole('textbox', { name: 'Connector' }), 'crm');
    await user.type(
      within(dialog).getByRole('textbox', { name: 'URL' }),
      'https://api.example.com/x',
    );
    await user.click(within(dialog).getByRole('button', { name: 'Add step' }));

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]).toMatchObject({
      method: 'POST',
      path: `${WORKFLOW_PATH}/steps`,
      body: {
        type: 'connector.call',
        config: { connector: 'crm', url: 'https://api.example.com/x' },
      },
    });

    // The new step opens in the panel; its settings are a form, and no JSON is touched.
    const method = await screen.findByRole('combobox', { name: 'Method' });
    await user.selectOptions(method, 'POST');
    await user.click(screen.getByRole('button', { name: 'Save now' }));

    await waitFor(() => expect(writes(calls)).toHaveLength(2));
    expect(writes(calls)[1]).toMatchObject({
      method: 'PATCH',
      path: `${WORKFLOW_PATH}/steps/n1`,
      body: { config: { connector: 'crm', url: 'https://api.example.com/x', method: 'POST' } },
    });
    expect(writes(calls)).toHaveLength(2);
  });

  it('keeps the dialog open and shows the refusal under the field when the add is refused', async () => {
    stubBuilderApi({
      steps: [{ id: 'a', type: 'echo', name: 'Say hi' }],
      override: (call) =>
        call.method === 'POST' && call.path === `${WORKFLOW_PATH}/steps`
          ? problem(400, { errors: { 'steps[1].config': 'url: TOO_LONG (max 2048)' } })
          : undefined,
    });
    open();
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Add step' }));
    await user.click(
      await within(screen.getByRole('dialog', { name: 'Add a step' })).findByRole('button', {
        name: 'Call a connector',
      }),
    );
    const dialog = await screen.findByRole('dialog', { name: 'Add step: Call a connector' });
    await user.type(within(dialog).getByRole('textbox', { name: 'Connector' }), 'crm');
    await user.type(within(dialog).getByRole('textbox', { name: 'URL' }), 'https://x.test');
    await user.click(within(dialog).getByRole('button', { name: 'Add step' }));

    expect(await within(dialog).findByText('At most 2048 characters')).toBeInTheDocument();
    expect(dialog).toHaveAttribute('open');
    expect(within(dialog).getByRole('textbox', { name: 'Connector' })).toHaveValue('crm');
  });

  it('returns to the palette when the dialog is cancelled, and adds nothing', async () => {
    const { calls } = stubBuilderApi({ steps: [{ id: 'a', type: 'echo', name: 'Say hi' }] });
    open();
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Add step' }));
    await user.click(
      await within(screen.getByRole('dialog', { name: 'Add a step' })).findByRole('button', {
        name: 'Render video',
      }),
    );
    const dialog = await screen.findByRole('dialog', { name: 'Add step: Render video' });
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));

    expect(screen.getByRole('dialog', { name: 'Add a step' })).toHaveAttribute('open');
    expect(writes(calls)).toHaveLength(0);
  });
});
