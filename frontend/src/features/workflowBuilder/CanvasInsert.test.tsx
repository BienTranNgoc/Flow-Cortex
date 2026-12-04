import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { writes } from './builderTestKit';
import {
  installCanvasEnvironment,
  openCanvas,
  restoreCanvasEnvironment,
  findNode,
} from './canvasTestKit';

describe('insert a step on the canvas', () => {
  beforeEach(installCanvasEnvironment);
  afterEach(restoreCanvasEnvironment);

  it('sends position 2 from the button after step 1 and shows A, Echo, B, C', async () => {
    const { calls } = openCanvas();
    const user = userEvent.setup();

    await findNode(1);
    await user.click(await screen.findByRole('button', { name: 'Insert step here, after step 1' }));
    const palette = await screen.findByRole('dialog', { name: 'Add a step' });
    await user.click(within(palette).getByRole('button', { name: 'Echo' }));

    await waitFor(() =>
      expect(writes(calls)).toEqual([
        { method: 'POST', path: '/api/v1/workflows/w1/steps', body: { type: 'echo', position: 2 } },
      ]),
    );
    await findNode(2, 4);
    expect(await screen.findAllByRole('button', { name: /^Step \d of 4/ })).toHaveLength(4);
  });

  it('sends position 4 from the button after the last of three, and from A on the focused last node', async () => {
    const { calls } = openCanvas();
    const user = userEvent.setup();

    await findNode(3);
    await user.click(await screen.findByRole('button', { name: 'Insert step here, after step 3' }));
    await user.click(
      within(await screen.findByRole('dialog', { name: 'Add a step' })).getByRole('button', {
        name: 'Echo',
      }),
    );
    await waitFor(() => expect(writes(calls).at(-1)?.body).toEqual({ type: 'echo', position: 4 }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());

    const second = await findNode(2, 4);
    act(() => second.focus());
    await user.keyboard('a');
    await user.click(
      within(await screen.findByRole('dialog', { name: 'Add a step' })).getByRole('button', {
        name: 'Echo',
      }),
    );

    await waitFor(() => expect(writes(calls).at(-1)?.body).toEqual({ type: 'echo', position: 3 }));
  });
});
