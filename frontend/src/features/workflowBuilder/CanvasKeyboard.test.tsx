import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import i18n from '../../lib/i18n';
import { writes } from './builderTestKit';
import {
  CANVAS_STEPS,
  clickNode,
  findNode,
  installCanvasEnvironment,
  openCanvas,
  preloadCanvasChunk,
  restoreCanvasEnvironment,
} from './canvasTestKit';

describe('canvas keyboard path', () => {
  beforeAll(preloadCanvasChunk);
  beforeEach(installCanvasEnvironment);
  afterEach(async () => {
    restoreCanvasEnvironment();
    await i18n.changeLanguage('en');
  });

  it('moves focus to node 3 with two ArrowRight presses and names it', async () => {
    openCanvas();
    const user = userEvent.setup();

    const first = await findNode(1);
    act(() => first.focus());
    await user.keyboard('{ArrowRight}{ArrowRight}');

    const third = await findNode(3);
    expect(third).toHaveFocus();
    expect(third).toHaveAccessibleName('Step 3 of 3: C, Echo, reads the previous step');
  });

  it('builds the node name from the current language', async () => {
    await i18n.changeLanguage('vi');
    openCanvas();

    const third = await findNode(3);

    expect(third.getAttribute('aria-label')).toMatch(/^Bước 3 trên 3: C, /);
    expect(third.getAttribute('aria-label')).not.toMatch(/Step|\bof\b|reads/);
  });

  it('swaps steps 2 and 3 with one PUT on Alt+ArrowRight and keeps focus on the moved node', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const { calls } = openCanvas({
      steps: CANVAS_STEPS,
      override: (call) => (call.method === 'PUT' ? gate.then(() => undefined) : undefined),
    });
    const user = userEvent.setup();

    const second = await findNode(2);
    act(() => second.focus());
    await user.keyboard('{Alt>}{ArrowRight}{/Alt}');
    // A browser drops focus to the body when the reorder moves the focused node in the DOM.
    act(() => second.blur());
    release();

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]).toMatchObject({ method: 'PUT', body: { stepIds: ['a', 'c', 'b'] } });
    const moved = await screen.findByRole('button', { name: /^Step 3 of 3: B/ });
    await waitFor(() => expect(moved).toHaveFocus());
  });

  it('lets Tab leave the canvas without a trap', async () => {
    openCanvas();
    const user = userEvent.setup();

    const first = await findNode(1);
    act(() => first.focus());
    await user.tab();

    expect(document.activeElement).not.toBe(first);
    expect(document.activeElement?.closest('.wb-canvas__stage')).toBeNull();
    expect(document.activeElement).toHaveTextContent('Steps as a list (3 steps)');
  });

  it('ignores letters typed in the name field and opens Delete and Reads from on a node', async () => {
    openCanvas();
    const user = userEvent.setup();

    clickNode(await findNode(2));
    await user.type(await screen.findByRole('textbox', { name: 'Name' }), 'ac');
    expect(screen.queryByRole('dialog')).toBeNull();

    const second = await findNode(2);
    act(() => second.focus());
    await user.keyboard('c');
    expect(await screen.findByRole('dialog', { name: 'Reads from' })).toBeVisible();
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());

    act(() => second.focus());
    await user.keyboard('{Delete}');
    expect(await screen.findByRole('dialog', { name: 'Delete this step?' })).toBeVisible();
  });

  it('Reads from writes the order when the chosen step is named with digits only', async () => {
    const { calls } = openCanvas({
      steps: [
        { id: 'a', type: 'echo', name: 'A' },
        { id: 'b', type: 'echo', name: '1' },
        { id: 'c', type: 'echo', name: 'C' },
      ],
    });
    const user = userEvent.setup();
    const third = await findNode(3);
    act(() => third.focus());
    await user.keyboard('c');

    await user.click(await screen.findByRole('button', { name: 'Step 2: 1' }));

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]?.body).toEqual({ inputRef: '{step:2}' });
  });
});
