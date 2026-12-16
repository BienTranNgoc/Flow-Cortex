import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { problem, stubBuilderApi } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEPS = [
  { id: 'a', type: 'echo', name: 'A' },
  { id: 'b', type: 'echo', name: 'B' },
];

const CONFLICT = 'The resource was changed by another request; reload it and try again';

/** The workflow as another tab left it: step C appended, every write of this tab refused with 409. */
async function openStale() {
  const api = stubBuilderApi({
    steps: STEPS,
    override: (call) =>
      call.method === 'PUT' || call.method === 'PATCH'
        ? problem(409, { detail: CONFLICT })
        : undefined,
  });
  renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
  const user = userEvent.setup();
  const moveUp = await screen.findByRole('button', { name: 'Move up B' });
  api.state.steps.push({ id: 'c', type: 'echo', name: 'C' });
  await user.click(moveUp);
  return { api, user };
}

const order = () =>
  within(screen.getByRole('list'))
    .getAllByRole('listitem')
    .map((row) => row.querySelector('.wb-step__name')?.textContent);

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('stale step list', () => {
  it('rolls the order back, shows the reload block, and tells a config-only 409 apart from a rename', async () => {
    const { user } = await openStale();

    const block = await screen.findByText(/This workflow changed in another tab or window/);
    expect(within(block.parentElement as HTMLElement).getByRole('button')).toHaveTextContent(
      'Reload steps',
    );
    expect(order()).toEqual(['A', 'B']);

    await user.click(screen.getByRole('button', { name: 'Edit B' }));
    fireEvent.change(screen.getByRole('textbox', { name: 'Settings (JSON)' }), {
      target: { value: '{"profile":"fast"}' },
    });
    await user.click(screen.getByRole('button', { name: 'Save now' }));

    const panel = screen.getByRole('region', { name: /Step 2/ });
    expect(await within(panel).findByText(/changed at the same moment elsewhere/)).toBeVisible();
    expect(within(panel).getByRole('button', { name: 'Reload' })).toBeVisible();
    expect(within(panel).queryByText(/refer to this name/)).toBeNull();
    expect(within(panel).getByRole('textbox', { name: 'Settings (JSON)' })).toHaveValue(
      '{"profile":"fast"}',
    );
  });

  it('keeps unsaved field text through Reload steps', async () => {
    const { user } = await openStale();
    await screen.findByRole('button', { name: 'Reload steps' });
    await user.click(screen.getByRole('button', { name: 'Edit A' }));
    const name = screen.getByRole('textbox', { name: 'Name' });
    // No focus change: leaving the field would send the text, which this test must not do.
    fireEvent.change(name, { target: { value: 'Typed' } });

    fireEvent.click(screen.getByRole('button', { name: 'Reload steps' }));

    await waitFor(() => expect(order()).toEqual(['A', 'B', 'C']));
    expect(screen.getByRole('textbox', { name: 'Name' })).toHaveValue('Typed');
  });

  it('Undo and Redo disabled after Reload steps', async () => {
    let stale = false;
    const api = stubBuilderApi({
      steps: STEPS,
      override: (call) =>
        stale && call.method === 'PUT' ? problem(409, { detail: CONFLICT }) : undefined,
    });
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    const user = userEvent.setup();
    const undo = () => screen.getByRole('button', { name: 'Undo' });
    const redo = () => screen.getByRole('button', { name: 'Redo' });
    const disabled = (button: HTMLElement) => button.getAttribute('aria-disabled') === 'true';

    await user.click(await screen.findByRole('button', { name: 'Move up B' }));
    await waitFor(() => expect(disabled(undo())).toBe(false));
    await user.click(undo());
    await waitFor(() => expect(disabled(redo())).toBe(false));
    await user.click(redo());
    await waitFor(() => expect(disabled(redo())).toBe(true));
    expect(disabled(undo())).toBe(false);

    stale = true;
    api.state.steps.push({ id: 'c', type: 'echo', name: 'C' });
    await user.click(screen.getByRole('button', { name: 'Move down B' }));
    await user.click(await screen.findByRole('button', { name: 'Reload steps' }));

    await waitFor(() => expect(order()).toEqual(['B', 'A', 'C']));
    expect(disabled(undo())).toBe(true);
    expect(disabled(redo())).toBe(true);
  });

  it('shows A, B, C after Reload steps and drops the block', async () => {
    const { user } = await openStale();

    await user.click(await screen.findByRole('button', { name: 'Reload steps' }));

    await waitFor(() => expect(order()).toEqual(['A', 'B', 'C']));
    expect(screen.queryByRole('button', { name: 'Reload steps' })).toBeNull();
  });
});
