import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { problem, stubBuilderApi, writes } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEPS = [
  { id: 'a', type: 'echo', name: 'A' },
  { id: 'b', type: 'echo', name: 'B' },
  { id: 'c', type: 'echo', name: 'C' },
];

function open() {
  renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
  return userEvent.setup();
}

const order = () =>
  within(screen.getByRole('list'))
    .getAllByRole('listitem')
    .map((row) => row.querySelector('.wb-step__name')?.textContent);

describe('step actions', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  it('moves the last step up twice with two PUTs and announces the result', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();

    const up = await screen.findByRole('button', { name: 'Move up C' });
    await user.click(up);
    await waitFor(() => expect(order()).toEqual(['A', 'C', 'B']));
    await user.click(up);

    await waitFor(() => expect(order()).toEqual(['C', 'A', 'B']));
    expect(writes(calls).map(({ method, body }) => [method, body])).toEqual([
      ['PUT', { stepIds: ['a', 'c', 'b'] }],
      ['PUT', { stepIds: ['c', 'a', 'b'] }],
    ]);
    expect(up).toHaveFocus();
    expect(await screen.findByText('Step C moved to position 1 of 3')).toBeInTheDocument();
  });

  it('disables a move at the end of the list without losing focus', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();

    const up = await screen.findByRole('button', { name: 'Move up C' });
    await user.click(up);
    await user.click(up);
    await waitFor(() => expect(order()).toEqual(['C', 'A', 'B']));
    expect(up).toHaveAttribute('aria-disabled', 'true');
    expect(up).toHaveFocus();
    await user.click(up);

    expect(writes(calls)).toHaveLength(2);
    expect(screen.getByRole('button', { name: 'Move down B' })).toHaveAttribute(
      'aria-disabled',
      'true',
    );
  });

  it('rolls the list back and says why when the server refuses the order', async () => {
    stubBuilderApi({
      steps: STEPS,
      override: (call) =>
        call.method === 'PUT'
          ? problem(422, {
              code: 'WORKFLOW_STEP_ORDER_INVALID',
              detail: 'Step 2 reads a later step',
              errors: { 'steps[1].inputRef': 'Step 2 reads a later step' },
            })
          : undefined,
    });
    const user = open();

    await user.click(await screen.findByRole('button', { name: 'Move up C' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'This order would make step 2 read a step that comes after it.',
    );
    expect(order()).toEqual(['A', 'B', 'C']);
  });

  it('puts focus on the next row Edit button after deleting a middle step', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();

    await user.click(await screen.findByRole('button', { name: 'Delete B' }));
    const dialog = screen.getByRole('dialog', { name: 'Delete this step?' });
    expect(within(dialog).getByText('Step "B" will be deleted.')).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Delete' }));

    await waitFor(() => expect(order()).toEqual(['A', 'C']));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Edit C' })).toHaveFocus());
    expect(writes(calls).map(({ method, path }) => [method, path])).toEqual([
      ['DELETE', '/api/v1/workflows/w1/steps/b'],
    ]);
  });

  it('puts focus on Add step after deleting the only step', async () => {
    stubBuilderApi({ steps: [STEPS[0] as (typeof STEPS)[number]] });
    const user = open();

    await user.click(await screen.findByRole('button', { name: 'Delete A' }));
    await user.click(
      within(screen.getByRole('dialog', { name: 'Delete this step?' })).getByRole('button', {
        name: 'Delete',
      }),
    );

    expect(await screen.findByText('This workflow has no steps yet.')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Add step' })).toHaveFocus());
  });

  it('sends nothing when Escape closes the confirmation', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    const button = await screen.findByRole('button', { name: 'Delete B' });

    await user.click(button);
    await user.keyboard('{Escape}');

    await waitFor(() => expect(button).toHaveFocus());
    expect(writes(calls)).toHaveLength(0);
    expect(order()).toEqual(['A', 'B', 'C']);
  });
});
