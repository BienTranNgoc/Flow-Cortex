import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { writes } from './builderTestKit';
import {
  clickNode,
  installCanvasEnvironment,
  openCanvas,
  preloadCanvasChunk,
  restoreCanvasEnvironment,
  findNode,
} from './canvasTestKit';

describe('insert a step on the canvas', () => {
  beforeAll(preloadCanvasChunk);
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

  it('duplicates a step from the Duplicate button on its node, one POST right after it', async () => {
    const { calls } = openCanvas();
    const user = userEvent.setup();

    await findNode(2);
    const onNode = screen
      .getAllByRole('button', { name: 'Duplicate B' })
      .find((button) => button.closest('.wb-node'));
    expect(onNode).toBeDefined();
    expect(onNode).toHaveAttribute('tabindex', '-1');
    await user.click(onNode as HTMLElement);

    await waitFor(() =>
      expect(writes(calls)).toEqual([
        {
          method: 'POST',
          path: '/api/v1/workflows/w1/steps',
          body: { type: 'echo', name: 'B (copy)', position: 3 },
        },
      ]),
    );
  });

  it('duplicates the focused node on D, and ignores D typed in the name field', async () => {
    const { calls } = openCanvas();
    const user = userEvent.setup();

    clickNode(await findNode(2));
    await user.type(await screen.findByRole('textbox', { name: 'Name' }), 'd');
    const posts = () => writes(calls).filter((call) => call.method === 'POST');
    expect(posts()).toEqual([]);

    const second = await findNode(2);
    act(() => second.focus());
    await user.keyboard('d');

    await waitFor(() => expect(posts()).toHaveLength(1));
    expect(posts()[0]).toMatchObject({
      path: '/api/v1/workflows/w1/steps',
      body: { type: 'echo', position: 3 },
    });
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
