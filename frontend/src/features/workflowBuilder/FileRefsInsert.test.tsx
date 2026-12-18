import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {
  findNode,
  installCanvasEnvironment,
  openCanvas,
  preloadCanvasChunk,
  restoreCanvasEnvironment,
} from './canvasTestKit';

describe('insert a file-reading step on the canvas', () => {
  beforeAll(preloadCanvasChunk);
  beforeEach(installCanvasEnvironment);
  afterEach(restoreCanvasEnvironment);

  it('lists the outputs of steps 1 to 3 only when inserting after step 3 of 5', async () => {
    openCanvas({
      steps: Array.from({ length: 5 }, (_, index) => ({
        id: `s${index + 1}`,
        type: 'fetch_video',
        name: `Fetch ${index + 1}`,
        mode: 'remote' as const,
      })),
    });
    const user = userEvent.setup();

    await findNode(1, 5);
    await user.click(await screen.findByRole('button', { name: 'Insert step here, after step 3' }));
    const palette = await screen.findByRole('dialog', { name: 'Add a step' });
    await user.click(within(palette).getByRole('button', { name: 'Flip video' }));

    const dialog = await screen.findByRole('dialog', { name: 'Add step: Flip video' });
    const select = within(dialog).getByRole('combobox', { name: /Video/ });
    expect(
      within(select)
        .getAllByRole('option')
        .map((option) => option.textContent),
    ).toEqual([
      'Choose a source file',
      'Step 1 · Fetch 1 → Video',
      'Step 2 · Fetch 2 → Video',
      'Step 3 · Fetch 3 → Video',
    ]);
  });
});
