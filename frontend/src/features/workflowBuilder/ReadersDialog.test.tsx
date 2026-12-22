import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, type FakeReply, type RecordedCall } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { problem, stubBuilderApi } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEPS = [
  { id: 'a', type: 'echo', name: 'A' },
  { id: 'b', type: 'echo', name: 'B' },
  { id: 'c', type: 'echo', name: 'C' },
  { id: 'd', type: 'echo', name: 'D', inputRef: '{step:2}' },
];

const node = (id: string, stepOrder: number, name: string) => ({
  id,
  stepOrder,
  name,
  type: 'echo',
  mode: 'inline',
});

const GRAPH = {
  workflowId: 'w1',
  nodes: [node('a', 1, 'A'), node('b', 2, 'B'), node('c', 3, 'C'), node('d', 4, 'D')],
  edges: [
    { fromStepId: 'a', toStepId: 'b', kind: 'previous' },
    { fromStepId: 'b', toStepId: 'c', kind: 'outputInput' },
    { fromStepId: 'b', toStepId: 'd', kind: 'reference' },
    { fromStepId: 'c', toStepId: 'd', kind: 'previous' },
  ],
  problems: [],
};

const REFUSED = 'Step 2 is read by other steps';

/** Refuses the first `refusals` deletes of step B with 409 and answers the graph read. */
function serve(graph: unknown, refusals: number) {
  let refused = 0;
  return (call: RecordedCall): FakeReply | undefined => {
    if (call.method === 'GET' && call.path === '/api/v1/workflows/w1/graph') {
      return { status: 200, body: graph };
    }
    if (call.method === 'DELETE' && call.path.endsWith('/steps/b') && refused < refusals) {
      refused += 1;
      return problem(409, { detail: REFUSED });
    }
    return undefined;
  };
}

async function deleteStep(name: string) {
  const user = userEvent.setup();
  renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
  await user.click(await screen.findByRole('button', { name: `Delete ${name}` }));
  await user.click(
    within(screen.getByRole('dialog', { name: 'Delete this step?' })).getByRole('button', {
      name: 'Delete',
    }),
  );
  return user;
}

const readersDialog = () => screen.findByRole('dialog', { name: 'Other steps read this step' });
const deletes = (calls: RecordedCall[]) => calls.filter((call) => call.method === 'DELETE');

describe('ReadersDialog', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  it('lists both readers, and each Edit this step button closes the dialog and selects that step', async () => {
    stubBuilderApi({ steps: STEPS, override: serve(GRAPH, 1) });
    const user = await deleteStep('B');

    const dialog = await readersDialog();
    expect(within(dialog).getByText(REFUSED)).toBeInTheDocument();
    const rows = within(dialog).getAllByRole('listitem');
    expect(rows.map((row) => row.textContent)).toEqual([
      expect.stringContaining('Step 3: C'),
      expect.stringContaining('Step 4: D'),
    ]);

    await user.click(
      within(rows[1] as HTMLElement).getByRole('button', { name: /Edit this step/ }),
    );

    expect(dialog).not.toHaveAttribute('open');
    expect(await screen.findByRole('heading', { name: /Step 4/ })).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('textbox', { name: 'Name' })).toHaveFocus());
  });

  it('sends one DELETE when Try delete again is pressed and removes the step', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS, override: serve(GRAPH, 1) });
    const user = await deleteStep('B');
    const dialog = await readersDialog();
    expect(deletes(calls)).toHaveLength(1);

    await user.click(within(dialog).getByRole('button', { name: 'Try delete again' }));

    await waitFor(() => expect(dialog).not.toHaveAttribute('open'));
    expect(deletes(calls)).toHaveLength(2);
    await waitFor(() =>
      expect(screen.queryByRole('button', { name: 'Delete B' })).not.toBeInTheDocument(),
    );
  });

  it('shows the server sentence and Reload when the fresh graph holds no reader', async () => {
    const { calls } = stubBuilderApi({
      steps: STEPS,
      override: serve({ ...GRAPH, edges: [GRAPH.edges[0]] }, 1),
    });
    const user = await deleteStep('B');
    const dialog = await readersDialog();

    expect(within(dialog).getByText(REFUSED)).toBeInTheDocument();
    expect(within(dialog).queryByRole('listitem')).not.toBeInTheDocument();
    const before = calls.filter((call) => call.path === '/api/v1/workflows/w1').length;
    await user.click(within(dialog).getByRole('button', { name: 'Reload' }));

    await waitFor(() =>
      expect(calls.filter((call) => call.path === '/api/v1/workflows/w1').length).toBeGreaterThan(
        before,
      ),
    );
    expect(dialog).not.toHaveAttribute('open');
  });

  it('forgets the undo history when the owner presses Reload in the dialog', async () => {
    stubBuilderApi({
      steps: STEPS,
      override: serve({ ...GRAPH, edges: [GRAPH.edges[0]] }, 1),
    });
    const user = userEvent.setup();
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    const undo = () => screen.getByRole('button', { name: 'Undo' });
    await user.click(await screen.findByRole('button', { name: 'Move up C' }));
    await waitFor(() => expect(undo()).not.toHaveAttribute('aria-disabled', 'true'));
    await user.click(await screen.findByRole('button', { name: 'Delete B' }));
    await user.click(
      within(screen.getByRole('dialog', { name: 'Delete this step?' })).getByRole('button', {
        name: 'Delete',
      }),
    );
    const dialog = await readersDialog();

    await user.click(within(dialog).getByRole('button', { name: 'Reload' }));

    await waitFor(() => expect(undo()).toHaveAttribute('aria-disabled', 'true'));
  });

  it('never opens for a step nothing reads explicitly', async () => {
    stubBuilderApi({ steps: STEPS.slice(0, 3), override: serve(GRAPH, 0) });
    await deleteStep('B');

    await waitFor(() =>
      expect(screen.queryByRole('button', { name: 'Delete B' })).not.toBeInTheDocument(),
    );
    expect(screen.queryByRole('dialog', { name: 'Other steps read this step' })).toBeNull();
  });
});
