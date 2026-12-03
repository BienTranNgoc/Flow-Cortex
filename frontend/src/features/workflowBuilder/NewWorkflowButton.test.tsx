import { setToken } from '@flow-cortex/api-client';
import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, useParams } from 'react-router-dom';
import { WorkflowsListPage } from '../workflow/WorkflowsListPage';
import { renderRoute, settled, stubApi } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { problem, stubBuilderApi, writes } from './builderTestKit';
import { NewWorkflowButton } from './NewWorkflowButton';

function Editor() {
  return <p>Editor of {useParams()['id']}</p>;
}

function open() {
  return renderRoute(
    '/workflows',
    '/workflows',
    <NewWorkflowButton />,
    <Route path="/workflows/:id/edit" element={<Editor />} />,
  );
}

const field = () => screen.getByRole('textbox', { name: 'Workflow name' });

describe('NewWorkflowButton', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
    setToken(null);
  });

  it('sits after the builder dashboard link on the workflows list', async () => {
    setToken('t', false);
    stubApi({
      'GET /api/v1/auth/me': {
        status: 200,
        body: { id: 'u1', email: 'a@b.dev', name: 'Ana', role: 'MEMBER' },
      },
      'GET /api/v1/workflows': { status: 200, body: [] },
      'GET /api/v1/capabilities': { status: 200, body: { mediaEnabled: true } },
    });
    const { queryClient } = renderRoute('/workflows', '/workflows', <WorkflowsListPage />);

    const link = await screen.findByRole('link', { name: 'Your workflow stats' });
    const button = screen.getByRole('button', { name: 'New workflow' });
    await settled(queryClient);
    expect(link.compareDocumentPosition(button) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it('creates with the default name on Enter and opens the editor', async () => {
    const { calls } = stubBuilderApi();
    open();
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'New workflow' }));
    expect(field()).toHaveValue('Untitled workflow');
    expect(field()).toHaveFocus();
    await user.keyboard('{Enter}');

    expect(await screen.findByText('Editor of new1')).toBeInTheDocument();
    expect(writes(calls).map(({ method, path, body }) => [method, path, body])).toEqual([
      ['POST', '/api/v1/workflows', { name: 'Untitled workflow' }],
    ]);
  });

  it('sends nothing for a blank name and flags the field', async () => {
    const { calls } = stubBuilderApi();
    open();
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'New workflow' }));
    await user.clear(field());
    await user.keyboard('{Enter}');

    expect(writes(calls)).toHaveLength(0);
    expect(field()).toHaveAttribute('aria-invalid', 'true');
    const error = screen.getByText('Enter a name.');
    expect(field().getAttribute('aria-describedby')).toBe(error.id);
  });

  it('keeps the dialog and the typed name when the server refuses the name', async () => {
    stubBuilderApi({
      override: (call) =>
        call.method === 'POST'
          ? problem(400, {
              detail: 'Invalid request',
              errors: { name: 'size must be between 1 and 255' },
            })
          : undefined,
    });
    open();
    const user = userEvent.setup();
    const long = 'x'.repeat(256);

    await user.click(screen.getByRole('button', { name: 'New workflow' }));
    await user.clear(field());
    await user.click(field());
    await user.paste(long);
    await user.keyboard('{Enter}');

    expect(await screen.findByText('size must be between 1 and 255')).toBeInTheDocument();
    expect(screen.getByRole('dialog', { name: 'New workflow' })).toBeInTheDocument();
    expect(field()).toHaveValue(long);
  });

  it('closes on Escape without a request and gives focus back to the button', async () => {
    const { calls } = stubBuilderApi();
    open();
    const user = userEvent.setup();
    const button = screen.getByRole('button', { name: 'New workflow' });

    await user.click(button);
    await user.keyboard('{Escape}');

    await waitFor(() => expect(button).toHaveFocus());
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });

  it('disables both buttons while the create is pending', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    stubBuilderApi({
      override: async (call) => {
        if (call.method === 'POST') await gate;
        return undefined;
      },
    });
    open();
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'New workflow' }));
    await user.click(screen.getByRole('button', { name: 'Create' }));

    expect(await screen.findByRole('button', { name: 'Creating' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Cancel' })).toBeDisabled();

    await act(async () => {
      release();
    });
    expect(await screen.findByText('Editor of new1')).toBeInTheDocument();
  });
});
