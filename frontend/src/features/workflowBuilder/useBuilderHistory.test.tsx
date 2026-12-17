import { act, fireEvent, renderHook, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, type FakeReply, type RecordedCall } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { problem, stubBuilderApi, writes } from './builderTestKit';
import {
  HISTORY_LIMIT,
  HistoryReplayError,
  useBuilderHistory,
  type HistoryEntry,
} from './useBuilderHistory';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const entry = (calls: string[], label = 'x', fail = false): HistoryEntry => ({
  label,
  operation: 'editStep',
  undo: async () => {
    calls.push(`undo ${label}`);
    if (fail) throw new Error('refused');
  },
  redo: async () => {
    calls.push(`redo ${label}`);
  },
});

describe('useBuilderHistory', () => {
  it('keeps at most 50 entries: 51 writes then 51 undos replay 50 and the 51st finds nothing', async () => {
    const calls: string[] = [];
    const { result } = renderHook(() => useBuilderHistory());
    act(() => {
      for (let n = 0; n < HISTORY_LIMIT + 1; n += 1) result.current.record(entry(calls, `e${n}`));
    });

    for (let n = 0; n < HISTORY_LIMIT + 1; n += 1) {
      await act(async () => {
        await result.current.undo();
      });
    }

    expect(calls).toHaveLength(HISTORY_LIMIT);
    expect(calls[0]).toBe('undo e50');
    expect(calls.at(-1)).toBe('undo e1');
    expect(result.current.canUndo).toBe(false);
  });

  it('clears redo when a new write is recorded', async () => {
    const calls: string[] = [];
    const { result } = renderHook(() => useBuilderHistory());
    act(() => result.current.record(entry(calls, 'a')));
    await act(async () => {
      await result.current.undo();
    });
    expect(result.current.canRedo).toBe(true);

    act(() => result.current.record(entry(calls, 'b')));

    expect(result.current.canRedo).toBe(false);
  });

  it('replays the original write on redo', async () => {
    const calls: string[] = [];
    const { result } = renderHook(() => useBuilderHistory());
    act(() => result.current.record(entry(calls, 'a')));
    await act(async () => {
      await result.current.undo();
    });
    await act(async () => {
      await result.current.redo();
    });

    expect(calls).toEqual(['undo a', 'redo a']);
    expect(result.current.canUndo).toBe(true);
  });

  it('keeps the stack when the request is refused', async () => {
    const { result } = renderHook(() => useBuilderHistory());
    act(() => result.current.record(entry([], 'a', true)));

    let caught: unknown;
    await act(async () => {
      caught = await result.current.undo().catch((error: unknown) => error);
    });

    expect(caught).toBeInstanceOf(HistoryReplayError);
    expect(result.current.canUndo).toBe(true);
    expect(result.current.canRedo).toBe(false);
  });

  it('forgets both stacks on clear', async () => {
    const calls: string[] = [];
    const { result } = renderHook(() => useBuilderHistory());
    act(() => {
      result.current.record(entry(calls, 'a'));
      result.current.record(entry(calls, 'b'));
    });
    await act(async () => {
      await result.current.undo();
    });
    expect(result.current.canUndo).toBe(true);
    expect(result.current.canRedo).toBe(true);

    act(() => result.current.clear());

    expect(result.current.canUndo).toBe(false);
    expect(result.current.canRedo).toBe(false);
    await act(async () => {
      expect(await result.current.undo()).toBeNull();
    });
    expect(calls).toEqual(['undo b']);
  });

  it('removes the undone entry itself and leaves Redo off when a write is recorded during the undo', async () => {
    const calls: string[] = [];
    let finish: () => void = () => undefined;
    const slow: HistoryEntry = {
      ...entry(calls, 'slow'),
      undo: () => new Promise<void>((resolve) => (finish = resolve)),
    };
    const { result } = renderHook(() => useBuilderHistory());
    act(() => result.current.record(slow));

    let pending: Promise<HistoryEntry | null> = Promise.resolve(null);
    act(() => {
      pending = result.current.undo();
    });
    act(() => result.current.record(entry(calls, 'fresh')));
    await act(async () => {
      finish();
      expect(await pending).toBe(slow);
    });

    expect(result.current.canRedo).toBe(false);
    await act(async () => {
      expect((await result.current.undo())?.label).toBe('fresh');
    });
    expect(result.current.canUndo).toBe(false);
    expect(calls).toEqual(['undo fresh']);
  });

  it('puts a redone entry in the past and keeps the redo side empty when a write is recorded during the redo', async () => {
    const calls: string[] = [];
    let finish: () => void = () => undefined;
    const slow: HistoryEntry = {
      ...entry(calls, 'slow'),
      redo: () => new Promise<void>((resolve) => (finish = resolve)),
    };
    const { result } = renderHook(() => useBuilderHistory());
    act(() => result.current.record(slow));
    await act(async () => {
      await result.current.undo();
    });

    let pending: Promise<HistoryEntry | null> = Promise.resolve(null);
    act(() => {
      pending = result.current.redo();
    });
    act(() => result.current.record(entry(calls, 'fresh')));
    await act(async () => {
      finish();
      expect(await pending).toBe(slow);
    });

    expect(result.current.canRedo).toBe(false);
    expect(result.current.canUndo).toBe(true);
    // Both the fresh write and the redone entry are in the past, the redone one on top.
    calls.length = 0;
    for (let n = 0; n < 2; n += 1) {
      await act(async () => {
        await result.current.undo();
      });
    }
    expect(calls).toEqual(['undo slow', 'undo fresh']);
    expect(result.current.canUndo).toBe(false);
  });

  it('keeps the past within 50 when a redone entry lands behind a write recorded during the redo', async () => {
    const calls: string[] = [];
    let finish: () => void = () => undefined;
    const slow: HistoryEntry = {
      ...entry(calls, 'slow'),
      redo: () => new Promise<void>((resolve) => (finish = resolve)),
    };
    const { result } = renderHook(() => useBuilderHistory());
    act(() => {
      for (let n = 0; n < HISTORY_LIMIT - 1; n += 1) result.current.record(entry(calls, `e${n}`));
      result.current.record(slow);
    });
    await act(async () => {
      await result.current.undo();
    });

    let pending: Promise<HistoryEntry | null> = Promise.resolve(null);
    act(() => {
      pending = result.current.redo();
    });
    act(() => result.current.record(entry(calls, 'fresh')));
    await act(async () => {
      finish();
      await pending;
    });

    calls.length = 0;
    for (let n = 0; n < HISTORY_LIMIT + 1; n += 1) {
      await act(async () => {
        await result.current.undo();
      });
    }
    expect(calls).toHaveLength(HISTORY_LIMIT);
  });

  it('keeps the history empty when clear runs while an undo is in flight', async () => {
    const calls: string[] = [];
    let finish: () => void = () => undefined;
    const slow: HistoryEntry = {
      ...entry(calls, 'slow'),
      undo: () => new Promise<void>((resolve) => (finish = resolve)),
    };
    const { result } = renderHook(() => useBuilderHistory());
    act(() => result.current.record(slow));

    let pending: Promise<HistoryEntry | null> = Promise.resolve(null);
    act(() => {
      pending = result.current.undo();
    });
    act(() => result.current.clear());
    await act(async () => {
      finish();
      expect(await pending).toBeNull();
    });

    expect(result.current.canUndo).toBe(false);
    expect(result.current.canRedo).toBe(false);
  });

  it('drops a refusal that answers after clear', async () => {
    let fail: (reason: Error) => void = () => undefined;
    const slow: HistoryEntry = {
      ...entry([], 'slow'),
      undo: () => new Promise<void>((_, reject) => (fail = reject)),
    };
    const { result } = renderHook(() => useBuilderHistory());
    act(() => result.current.record(slow));

    let pending: Promise<HistoryEntry | null> = Promise.resolve(null);
    act(() => {
      pending = result.current.undo();
    });
    act(() => result.current.clear());
    await act(async () => {
      fail(new Error('refused'));
      expect(await pending).toBeNull();
    });
  });
});

const STEPS = [
  { id: 'a', type: 'echo', name: 'A' },
  { id: 'b', type: 'echo', name: 'Greet' },
  { id: 'c', type: 'echo', name: 'C' },
];

const undoButton = () => screen.getByRole('button', { name: 'Undo' });
const redoButton = () => screen.getByRole('button', { name: 'Redo' });
const isDisabled = (button: HTMLElement) => button.getAttribute('aria-disabled') === 'true';

function open() {
  renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
  return userEvent.setup();
}

describe('undo and redo on the page', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  it('sends the old name for an undone rename and enables Redo', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    await user.click(await screen.findByRole('button', { name: 'Edit Greet' }));
    fireEvent.change(screen.getByRole('textbox', { name: 'Name' }), { target: { value: 'Hi' } });
    await user.click(screen.getByRole('button', { name: 'Save now' }));
    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(isDisabled(redoButton())).toBe(true);

    await user.click(undoButton());

    await waitFor(() => expect(writes(calls)).toHaveLength(2));
    expect(writes(calls)[1]).toMatchObject({
      method: 'PATCH',
      path: '/api/v1/workflows/w1/steps/b',
      body: { name: 'Greet' },
    });
    expect(isDisabled(redoButton())).toBe(false);
  });

  it('redoes an edit on the id the redone add created, not the one it deleted', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    await user.click(await screen.findByRole('button', { name: 'Add step' }));
    await user.click(await screen.findByRole('button', { name: 'Echo' }));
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

  it('sends a DELETE of the new step when an add is undone, and the original add again on redo', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    await user.click(await screen.findByRole('button', { name: 'Add step' }));
    await user.click(await screen.findByRole('button', { name: 'Echo' }));
    await waitFor(() => expect(writes(calls)).toHaveLength(1));

    await user.click(undoButton());
    await waitFor(() => expect(writes(calls)).toHaveLength(2));
    expect(writes(calls)[1]).toMatchObject({
      method: 'DELETE',
      path: '/api/v1/workflows/w1/steps/n1',
    });

    await user.click(redoButton());
    await waitFor(() => expect(writes(calls)).toHaveLength(3));
    expect(writes(calls)[2]).toMatchObject({ method: 'POST', body: { type: 'echo' } });
  });

  it('redoes a reorder with the id the redone add created, not the one it deleted', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    await user.click(await screen.findByRole('button', { name: 'Add step' }));
    await user.click(await screen.findByRole('button', { name: 'Echo' }));
    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    await user.click(await screen.findByRole('button', { name: 'Move up Echo' }));
    await waitFor(() => expect(writes(calls)).toHaveLength(2));
    expect(writes(calls)[1]?.body).toEqual({ stepIds: ['a', 'b', 'n1', 'c'] });

    await user.click(undoButton());
    await waitFor(() => expect(writes(calls)).toHaveLength(3));
    expect(writes(calls)[2]?.body).toEqual({ stepIds: ['a', 'b', 'c', 'n1'] });
    await user.click(undoButton());
    await waitFor(() => expect(writes(calls)).toHaveLength(4));
    expect(writes(calls)[3]).toMatchObject({ method: 'DELETE' });
    await user.click(redoButton());
    await waitFor(() => expect(writes(calls)).toHaveLength(5));
    expect(writes(calls)[4]).toMatchObject({ method: 'POST' });
    await user.click(redoButton());

    await waitFor(() => expect(writes(calls)).toHaveLength(6));
    expect(writes(calls)[5]).toMatchObject({
      method: 'PUT',
      body: { stepIds: ['a', 'b', 'n2', 'c'] },
    });
  });

  it('sends the previous sequence when a reorder is undone', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    await user.click(await screen.findByRole('button', { name: 'Move up C' }));
    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]?.body).toEqual({ stepIds: ['a', 'c', 'b'] });

    await user.click(undoButton());

    await waitFor(() => expect(writes(calls)).toHaveLength(2));
    expect(writes(calls)[1]).toMatchObject({ method: 'PUT', body: { stepIds: ['a', 'b', 'c'] } });
  });

  it('opens the readers dialog and keeps Undo enabled when the undo is refused with 409', async () => {
    const override = (call: RecordedCall): FakeReply | undefined => {
      if (call.method === 'DELETE' && call.path.endsWith('/steps/n1')) {
        return problem(409, { detail: 'Step 4 is read by other steps' });
      }
      if (call.method === 'GET' && call.path === '/api/v1/workflows/w1/graph') {
        return {
          status: 200,
          body: {
            workflowId: 'w1',
            nodes: [
              { id: 'n1', stepOrder: 4, name: 'Echo', type: 'echo', mode: 'inline' },
              { id: 'b', stepOrder: 2, name: 'Greet', type: 'echo', mode: 'inline' },
            ],
            edges: [{ fromStepId: 'n1', toStepId: 'b', kind: 'reference' }],
            problems: [],
          },
        };
      }
      return undefined;
    };
    const { calls } = stubBuilderApi({ steps: STEPS, override });
    const user = open();
    await user.click(await screen.findByRole('button', { name: 'Add step' }));
    await user.click(await screen.findByRole('button', { name: 'Echo' }));
    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    await screen.findByRole('button', { name: 'Delete Echo' });

    await user.click(undoButton());

    const dialog = await screen.findByRole('dialog', { name: 'Other steps read this step' });
    expect(within(dialog).getByText('Step 4 is read by other steps')).toBeInTheDocument();
    expect(isDisabled(undoButton())).toBe(false);
  });

  it('undoes a deleted step by adding it back at its position, and redoes by deleting it again', async () => {
    const { calls } = stubBuilderApi({ steps: STEPS });
    const user = open();
    await user.click(await screen.findByRole('button', { name: 'Delete Greet' }));
    await user.click(
      within(screen.getByRole('dialog', { name: 'Delete this step?' })).getByRole('button', {
        name: 'Delete',
      }),
    );
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Edit Greet' })).toBeNull());
    expect(isDisabled(undoButton())).toBe(false);

    await user.click(undoButton());
    await screen.findByRole('button', { name: 'Edit Greet' });
    const order = screen
      .getAllByRole('button', { name: /^Edit / })
      .map((button) => button.getAttribute('aria-label'));

    expect(order).toEqual(['Edit A', 'Edit Greet', 'Edit C']);
    expect(writes(calls).at(-1)).toEqual({
      method: 'POST',
      path: '/api/v1/workflows/w1/steps',
      body: { type: 'echo', name: 'Greet', position: 2 },
    });

    await user.click(redoButton());
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Edit Greet' })).toBeNull());
    expect(writes(calls).at(-1)?.method).toBe('DELETE');
  });

  it('words a refused undo of a step rename as a name still referenced, not a concurrent update', async () => {
    let refuse = false;
    const { calls } = stubBuilderApi({
      steps: STEPS,
      override: (call) =>
        refuse && call.method === 'PATCH' && call.body && 'name' in (call.body as object)
          ? problem(409, { detail: 'Step 3 reads this name' })
          : undefined,
    });
    const user = open();
    await user.click(await screen.findByRole('button', { name: 'Edit Greet' }));
    fireEvent.change(screen.getByRole('textbox', { name: 'Name' }), { target: { value: 'Hi' } });
    await user.click(screen.getByRole('button', { name: 'Save now' }));
    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    refuse = true;

    await user.click(undoButton());

    expect(await screen.findByText(/Other steps refer to this name/)).toBeVisible();
    expect(screen.queryByText(/changed at the same moment elsewhere/)).toBeNull();
    expect(isDisabled(undoButton())).toBe(false);
  });
});
