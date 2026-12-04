import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, type FakeReply, type RecordedCall } from '../../test/fakeApi';
import { problem, stubBuilderApi, writes } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEPS = [
  { id: 'a', type: 'echo', name: 'Script' },
  { id: 'b', type: 'echo', name: 'Middle' },
  { id: 'c', type: 'echo', name: 'Reader', inputRef: '{step:Script}' },
];

const GRAPH = {
  workflowId: 'w1',
  nodes: [
    { id: 'a', stepOrder: 1, name: 'Script', type: 'echo', mode: 'inline' },
    { id: 'b', stepOrder: 2, name: 'Middle', type: 'echo', mode: 'inline' },
    { id: 'c', stepOrder: 3, name: 'Reader', type: 'echo', mode: 'inline' },
  ],
  edges: [
    { fromStepId: 'a', toStepId: 'b', kind: 'previous' },
    { fromStepId: 'a', toStepId: 'c', kind: 'reference' },
  ],
  problems: [],
};

const answer = (call: RecordedCall): FakeReply | undefined => {
  if (call.path === '/api/v1/workflows/w1/graph') return { status: 200, body: GRAPH };
  if (call.method === 'PATCH' && call.path.endsWith('/steps/a')) {
    return problem(409, { detail: 'Step 3 reads this name' });
  }
  return undefined;
};

async function rename(from: string, to: string) {
  renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
  const user = userEvent.setup();
  await user.click(await screen.findByRole('button', { name: `Edit ${from}` }));
  const field = screen.getByRole('textbox', { name: 'Name' });
  await user.clear(field);
  await user.type(field, to);
  await user.click(screen.getByRole('button', { name: 'Save now' }));
  return { user, field };
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('renaming a step other steps name', () => {
  it('restores the old name and links the reading step', async () => {
    stubBuilderApi({ steps: STEPS, override: answer });
    const { user, field } = await rename('Script', 'Renamed');

    await waitFor(() => expect(field).toHaveValue('Script'));
    expect(field).toHaveAccessibleDescription(
      'Other steps refer to this name. Change them before renaming. Step 3 reads this name',
    );
    const link = await screen.findByRole('button', { name: 'Step 3: Reader' });
    await user.click(link);

    expect(await screen.findByRole('heading', { name: /Step 3/ })).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'Name' })).toHaveValue('Reader');
  });

  it('renames a step nothing refers to', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS, override: answer });
    const { field } = await rename('Middle', 'Centre');

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]).toMatchObject({ body: { name: 'Centre' } });
    await waitFor(() => expect(screen.getByRole('button', { name: 'Edit Centre' })).toBeVisible());
    expect(field).toHaveValue('Centre');
    expect(screen.queryByRole('alert')).toBeNull();
  });
});
