import { setToken, type ImportReviewResponse } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { stubDialogElement } from '../../test/dialog';
import { ADMIN_ME, renderRoute, settled, staffMe, stubApi, type Handler } from '../../test/fakeApi';
import { ExportWorkflowButton } from './ExportWorkflowButton';
import { WorkflowsPage } from './WorkflowsPage';

const REVIEW = 'POST /api/v1/admin/workflows/import/review';
const IMPORT = 'POST /api/v1/admin/workflows/import';
const BASE: Record<string, Handler> = {
  'GET /api/v1/auth/me': { status: 200, body: ADMIN_ME },
  'GET /api/v1/admin/workflows': {
    status: 200,
    body: { items: [], page: 0, size: 20, total: 0 },
  },
};

function review(overrides: Partial<ImportReviewResponse> = {}): ImportReviewResponse {
  return {
    token: 'tok-1',
    expiresAt: '2026-12-23T10:00:00Z',
    workflowName: 'Moved workflow',
    stepCount: 2,
    blocked: false,
    outbound: false,
    issues: [],
    outboundTargets: [],
    dataStoreKeys: [],
    ...overrides,
  };
}

/** Opens the dialog on a page stubbed with `routes`, and picks a file with this content. */
async function pick(routes: Record<string, Handler>, content = '{"formatVersion":1}') {
  const calls = stubApi({ ...BASE, ...routes });
  renderRoute(
    '/workflows',
    '/workflows',
    <WorkflowsPage />,
    <Route path="/workflows/:id" element={<p>Imported page</p>} />,
  );
  await userEvent.click(await screen.findByRole('button', { name: 'Import file' }));
  const dialog = await screen.findByRole('dialog', { name: 'Import a workflow' });
  await userEvent.upload(
    within(dialog).getByLabelText('Workflow file'),
    new File([content], 'workflow.json', { type: 'application/json' }),
  );
  const confirm = within(dialog).getByRole('button', { name: 'Import as draft' });
  return { calls, dialog, confirm };
}

beforeEach(() => setToken('admin-token-transfer', true));
afterEach(() => {
  setToken(null);
  vi.unstubAllGlobals();
});

describe('workflow import and export', () => {
  stubDialogElement();

  it('shows the preview first and creates the workflow only on confirm', async () => {
    const { calls, dialog, confirm } = await pick({
      [REVIEW]: { status: 200, body: review() },
      [IMPORT]: { status: 201, body: { id: 'new-1', name: 'Moved workflow' } },
    });

    expect(await within(dialog).findByText('Moved workflow')).toBeInTheDocument();
    expect(within(dialog).getByText('2 steps')).toBeInTheDocument();
    expect(calls.some((call) => call.path.endsWith('/import'))).toBe(false);

    await userEvent.click(confirm);

    expect(await screen.findByText('Imported page')).toBeInTheDocument();
    expect(calls.find((call) => call.path.endsWith('/import'))?.body).toEqual({
      token: 'tok-1',
      acknowledgeOutboundTargets: false,
    });
  });

  it('keeps a blocked file from being imported and names the step at fault', async () => {
    const { dialog, confirm } = await pick({
      [REVIEW]: {
        status: 200,
        body: review({
          blocked: true,
          issues: [
            { code: 'X', severity: 'blocking', stepOrder: 2, field: 'type', message: 'Unknown type' },
          ],
        }),
      },
    });

    expect(await within(dialog).findByText('Step 2: Unknown type')).toBeInTheDocument();
    expect(confirm).toBeDisabled();
  });

  it('asks for the outbound addresses to be acknowledged before importing', async () => {
    const { calls, dialog, confirm } = await pick({
      [REVIEW]: {
        status: 200,
        body: review({
          outbound: true,
          outboundTargets: [
            { stepOrder: 1, type: 'connector.call', field: 'url', value: 'https://example.test/hook' },
          ],
        }),
      },
      [IMPORT]: { status: 201, body: { id: 'new-1' } },
    });

    expect(await within(dialog).findByText('Step 1: https://example.test/hook')).toBeInTheDocument();
    expect(confirm).toBeDisabled();
    await userEvent.click(within(dialog).getByRole('checkbox'));
    await userEvent.click(confirm);

    expect(await screen.findByText('Imported page')).toBeInTheDocument();
    expect(calls.find((call) => call.path.endsWith('/import'))?.body).toMatchObject({
      acknowledgeOutboundTargets: true,
    });
  });

  it('names the data store entries the import writes', async () => {
    const { dialog } = await pick({
      [REVIEW]: { status: 200, body: review({ dataStoreKeys: ['notes', 'promo'] }) },
    });

    expect(await within(dialog).findByText('2 data store entries will be created')).toBeInTheDocument();
    expect(within(dialog).getByText('notes')).toBeInTheDocument();
    expect(within(dialog).getByText('promo')).toBeInTheDocument();
  });

  it('checks the same file again when it is chosen a second time', async () => {
    const { calls, dialog } = await pick({ [REVIEW]: { status: 200, body: review() } });
    await within(dialog).findByText('Moved workflow');
    expect(within(dialog).getByText('Chosen file: workflow.json')).toBeInTheDocument();
    const input = within(dialog).getByLabelText<HTMLInputElement>('Workflow file');
    expect(input.value).toBe('');

    await userEvent.upload(
      input,
      new File(['{"formatVersion":1}'], 'workflow.json', { type: 'application/json' }),
    );

    await waitFor(() =>
      expect(calls.filter((call) => call.path.endsWith('/review'))).toHaveLength(2),
    );
  });

  it('refuses a file that is not JSON without sending it', async () => {
    const { calls, dialog } = await pick({}, 'not json');

    expect(await within(dialog).findByRole('alert')).toHaveTextContent('not valid JSON');
    expect(calls.some((call) => call.method === 'POST')).toBe(false);
  });

  it('shows the server refusal of the file', async () => {
    const { dialog, confirm } = await pick({
      [REVIEW]: { status: 422, body: { status: 422, detail: 'Unsupported format version' } },
    });

    expect(await within(dialog).findByRole('alert')).toHaveTextContent('Unsupported format version');
    expect(confirm).toBeDisabled();
  });

  it('offers import only with the manage key', async () => {
    stubApi({
      ...BASE,
      'GET /api/v1/auth/me': { status: 200, body: staffMe('X', ['workflow.workflow.view']) },
    });
    const { queryClient } = renderRoute('/workflows', '/workflows', <WorkflowsPage />);
    await settled(queryClient);

    expect(screen.queryByRole('button', { name: 'Import file' })).not.toBeInTheDocument();
  });

  it('says why an export was refused', async () => {
    stubApi({
      'GET /api/v1/admin/workflows/w1/export': {
        status: 409,
        body: { status: 409, detail: 'This workflow cannot be exported' },
      },
    });
    renderRoute('/', '/', <ExportWorkflowButton workflowId="w1" />);

    await userEvent.click(screen.getByRole('button', { name: 'Export file' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('This workflow cannot be exported');
  });
});
