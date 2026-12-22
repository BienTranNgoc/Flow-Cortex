import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { stubMatchMedia } from '../../test/matchMedia';
import { problem, writes } from './builderTestKit';
import {
  CANVAS_STEPS,
  clickNode,
  findNode,
  installCanvasEnvironment,
  openCanvas,
  restoreCanvasEnvironment,
} from './canvasTestKit';

const loaded = vi.hoisted(() => vi.fn());

// The factory runs when the module is first imported, so the count shows when the canvas chunk is requested.
vi.mock('./BuilderCanvas', async (importOriginal) => {
  loaded();
  return importOriginal();
});

const pressed = (name: string) => screen.getByRole('button', { name });

describe('BuilderCanvas', () => {
  beforeEach(installCanvasEnvironment);
  afterEach(restoreCanvasEnvironment);

  // Keep this first: the module is imported once per file, by the first press of Canvas.
  it('requests the canvas code only after Canvas is pressed', async () => {
    openCanvas({ steps: CANVAS_STEPS }, false);
    const user = userEvent.setup();

    expect(await screen.findByRole('button', { name: 'Edit A' })).toBeVisible();
    expect(loaded).not.toHaveBeenCalled();

    await user.click(pressed('Canvas'));

    expect(await findNode(1)).toBeVisible();
    expect(loaded).toHaveBeenCalledTimes(1);
  }, 15_000);

  it('opens on Canvas at 1024 px and on List at 375 px', async () => {
    const wide = openCanvas({ steps: CANVAS_STEPS }, true);
    expect(await findNode(1)).toBeVisible();
    expect(pressed('Canvas')).toHaveAttribute('aria-pressed', 'true');
    expect(pressed('List')).toHaveAttribute('aria-pressed', 'false');
    wide.unmount();
    restoreCanvasEnvironment();
    installCanvasEnvironment();

    openCanvas({ steps: CANVAS_STEPS }, false);
    expect(await screen.findByRole('button', { name: 'Edit A' })).toBeVisible();
    expect(pressed('List')).toHaveAttribute('aria-pressed', 'true');
    expect(pressed('Canvas')).toHaveAttribute('aria-pressed', 'false');
  });

  it('shares the selection between the list and the canvas in both directions', async () => {
    openCanvas({ steps: CANVAS_STEPS }, false);
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Edit B' }));
    expect(screen.getByRole('region', { name: /Step 2/ })).toBeVisible();
    stubMatchMedia(true);
    await user.click(pressed('Canvas'));

    const second = await findNode(2);
    expect(second).toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByRole('region', { name: /Step 2/ })).toBeVisible();

    clickNode(await findNode(3));
    expect(screen.getByRole('region', { name: /Step 3/ })).toBeVisible();
    expect(second).toHaveAttribute('aria-pressed', 'false');
  });

  it('shows Retry when the graph read fails and leaves the list able to add a step', async () => {
    const { calls } = openCanvas({
      steps: CANVAS_STEPS,
      override: (call) => (call.path.endsWith('/graph') ? problem(500) : undefined),
    });
    const user = userEvent.setup();

    expect(await screen.findByText('Could not load the canvas.')).toBeVisible();
    expect(screen.getByRole('button', { name: 'Retry' })).toBeVisible();

    await user.click(screen.getByRole('button', { name: 'Add step' }));
    const palette = await screen.findByRole('dialog', { name: 'Add a step' });
    await user.click(await within(palette).findByRole('button', { name: 'Echo' }));

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]).toMatchObject({ method: 'POST', body: { type: 'echo' } });
  });

  it('draws the nodes once Retry succeeds', async () => {
    let failing = true;
    openCanvas({
      steps: CANVAS_STEPS,
      override: (call) => (failing && call.path.endsWith('/graph') ? problem(500) : undefined),
    });
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('Could not load the canvas.')).toBeVisible();
    failing = false;
    await user.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await findNode(1)).toHaveAccessibleName(/^Step 1 of 3: A/);
    expect(screen.getAllByRole('button', { name: /^Step \d of 3/ })).toHaveLength(3);
  });

  it('clears the selection and focuses the canvas heading when the selected step is gone', async () => {
    const view = openCanvas({ steps: CANVAS_STEPS });

    clickNode(await findNode(2));
    expect(screen.getByRole('region', { name: /Step 2/ })).toBeVisible();

    view.state.steps = view.state.steps.filter((step) => step.id !== 'b');
    await act(() => view.queryClient.invalidateQueries({ queryKey: ['workflows', 'w1'] }));

    await waitFor(() => expect(screen.queryByRole('region', { name: /Step 2/ })).toBeNull());
    expect(screen.getByRole('heading', { name: 'Workflow canvas' })).toHaveFocus();
  });
});
