import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { stubBuilderApi, writes } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEPS = [
  { id: 'a', type: 'echo', name: 'A' },
  { id: 'b', type: 'echo', name: 'Greet' },
  { id: 'c', type: 'echo', name: 'C' },
];

const undoButton = () => screen.getByRole('button', { name: 'Undo' });
const redoButton = () => screen.getByRole('button', { name: 'Redo' });

describe('history across re-created steps', () => {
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

  it('redoes an edit of a copy on the id the redone duplicate created', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    await user.click(await screen.findByRole('button', { name: 'Duplicate Greet' }));
    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    fireEvent.change(await screen.findByRole('textbox', { name: 'Name' }), {
      target: { value: 'Hi' },
    });
    await user.click(screen.getByRole('button', { name: 'Save now' }));
    await waitFor(() => expect(writes(calls)).toHaveLength(2));
    expect(writes(calls)[1]).toMatchObject({ path: '/api/v1/workflows/w1/steps/n1' });

    await user.click(undoButton());
    await waitFor(() => expect(writes(calls)).toHaveLength(3));
    await user.click(undoButton());
    await waitFor(() => expect(writes(calls)).toHaveLength(4));
    expect(writes(calls)[3]).toMatchObject({
      method: 'DELETE',
      path: '/api/v1/workflows/w1/steps/n1',
    });
    await user.click(redoButton());
    await waitFor(() => expect(writes(calls)).toHaveLength(5));
    expect(writes(calls)[4]).toMatchObject({ method: 'POST' });
    await user.click(redoButton());

    await waitFor(() => expect(writes(calls)).toHaveLength(6));
    expect(writes(calls)[5]).toMatchObject({
      method: 'PATCH',
      path: '/api/v1/workflows/w1/steps/n2',
      body: { name: 'Hi' },
    });
  });

  it('undoes an older edit on the id a delete-undo created after add, undo, redo, edit and delete', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    await user.click(await screen.findByRole('button', { name: 'Add step' }));
    await user.click(await screen.findByRole('button', { name: 'Echo' }));
    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    await user.click(undoButton());
    await waitFor(() => expect(writes(calls)).toHaveLength(2));
    await user.click(redoButton());
    await waitFor(() => expect(writes(calls)).toHaveLength(3));
    expect(writes(calls)[2]).toMatchObject({ method: 'POST' });
    await user.click(await screen.findByRole('button', { name: 'Edit Echo' }));
    fireEvent.change(await screen.findByRole('textbox', { name: 'Name' }), {
      target: { value: 'Hi' },
    });
    await user.click(screen.getByRole('button', { name: 'Save now' }));
    await waitFor(() => expect(writes(calls)).toHaveLength(4));
    expect(writes(calls)[3]).toMatchObject({ path: '/api/v1/workflows/w1/steps/n2' });

    await user.click(await screen.findByRole('button', { name: 'Delete Hi' }));
    await user.click(
      within(screen.getByRole('dialog', { name: 'Delete this step?' })).getByRole('button', {
        name: 'Delete',
      }),
    );
    await waitFor(() => expect(writes(calls)).toHaveLength(5));
    await user.click(undoButton());
    await waitFor(() => expect(writes(calls)).toHaveLength(6));
    expect(writes(calls)[5]).toMatchObject({ method: 'POST' });
    await user.click(undoButton());

    await waitFor(() => expect(writes(calls)).toHaveLength(7));
    expect(writes(calls)[6]).toMatchObject({
      method: 'PATCH',
      path: '/api/v1/workflows/w1/steps/n3',
      body: { name: '' },
    });
  });

  it('redoes a delete after its undo on the step that came back', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    await user.click(await screen.findByRole('button', { name: 'Delete Greet' }));
    await user.click(
      within(screen.getByRole('dialog', { name: 'Delete this step?' })).getByRole('button', {
        name: 'Delete',
      }),
    );
    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    await user.click(undoButton());
    await waitFor(() => expect(writes(calls)).toHaveLength(2));
    await user.click(redoButton());

    await waitFor(() => expect(writes(calls)).toHaveLength(3));
    expect(writes(calls)[2]).toMatchObject({
      method: 'DELETE',
      path: '/api/v1/workflows/w1/steps/n1',
    });
    expect(isRedoDisabled()).toBe(true);
  });

  for (const kind of ['add', 'duplicate'] as const) {
    it(`undoes a ${kind} on the id a delete-undo re-created, not the one it deleted`, async () => {
      const { calls } = stubBuilderApi({ steps: [{ id: 'a', type: 'echo', name: 'A' }] });
      const user = open();
      if (kind === 'add') {
        await user.click(await screen.findByRole('button', { name: 'Add step' }));
        await user.click(await screen.findByRole('button', { name: 'Echo' }));
      } else {
        await user.click(await screen.findByRole('button', { name: 'Duplicate A' }));
      }
      await waitFor(() => expect(writes(calls)).toHaveLength(1));
      await user.click(
        await screen.findByRole('button', {
          name: kind === 'add' ? 'Delete Echo' : 'Delete A (copy)',
        }),
      );
      await user.click(
        within(screen.getByRole('dialog', { name: 'Delete this step?' })).getByRole('button', {
          name: 'Delete',
        }),
      );
      await waitFor(() => expect(writes(calls)).toHaveLength(2));
      await user.click(undoButton());
      await waitFor(() => expect(writes(calls)).toHaveLength(3));
      expect(writes(calls)[2]).toMatchObject({ method: 'POST' });

      await user.click(undoButton());

      await waitFor(() => expect(writes(calls)).toHaveLength(4));
      expect(writes(calls)[3]).toMatchObject({
        method: 'DELETE',
        path: '/api/v1/workflows/w1/steps/n2',
      });
    });
  }
});

function isRedoDisabled() {
  return redoButton().getAttribute('aria-disabled') === 'true';
}
