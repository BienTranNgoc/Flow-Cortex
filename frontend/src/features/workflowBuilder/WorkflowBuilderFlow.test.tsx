import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { pinnableStepTypes, stubBuilderApi, WORKFLOW_PATH, writes } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

/** AC-18, builder half: fetch_video, llm.text with a model pin and probe on the fetched video, forms only. */
describe('WorkflowBuilderPage: a three-step workflow built only with forms', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  async function addFromPalette(user: ReturnType<typeof userEvent.setup>, label: string) {
    await user.click(screen.getByRole('button', { name: 'Add step' }));
    const palette = await screen.findByRole('dialog', { name: 'Add a step' });
    await user.click(await within(palette).findByRole('button', { name: label }));
  }

  it('adds the three steps, sets their params, pin and file reference, and saves with no JSON editor', async () => {
    const { calls } = stubBuilderApi({
      steps: [],
      stepTypes: pinnableStepTypes(),
      // fetch_video is free; llm.text costs more on a premium pin; probe has a per-run price.
      estimate: (steps) =>
        steps.map((step) => {
          if (step.type === 'fetch_video') {
            return 0;
          }
          if (step.type === 'llm.text') {
            return step.config?.model === 'gemini-pro' ? 8 : 1;
          }
          return 10;
        }),
    });
    renderRoute(
      '/workflows/:id/edit',
      '/workflows/w1/edit',
      <WorkflowBuilderPage />,
      <Route path="/workflows" element={<p>The list</p>} />,
    );
    const user = userEvent.setup();
    await screen.findByRole('heading', { level: 1 });
    const lastPatch = (stepId: string) =>
      writes(calls)
        .filter(
          (call) => call.method === 'PATCH' && call.path === `${WORKFLOW_PATH}/steps/${stepId}`,
        )
        .at(-1)?.body;

    // 1. fetch_video: the link and the quality are form fields.
    await addFromPalette(user, 'Fetch video from a link');
    await user.type(
      await screen.findByRole('textbox', { name: 'Video link' }),
      'https://example.com/clip.mp4',
    );
    await user.click(screen.getByRole('button', { name: 'Save now' }));
    await waitFor(() =>
      expect(lastPatch('n1')).toEqual({ config: { url: 'https://example.com/clip.mp4' } }),
    );
    await user.selectOptions(screen.getByRole('combobox', { name: 'Quality' }), '720p');
    await user.click(screen.getByRole('button', { name: 'Save now' }));
    await waitFor(() =>
      expect(lastPatch('n1')).toEqual({
        config: { url: 'https://example.com/clip.mp4', quality: '720p' },
      }),
    );

    // 2. llm.text: the prompt is a form field and the model is pinned with the pin control.
    await addFromPalette(user, 'Generate text with AI');
    await user.type(await screen.findByRole('textbox', { name: 'Prompt' }), 'Summarize the clip');
    await user.click(screen.getByRole('radio', { name: 'Specific model' }));
    await user.selectOptions(screen.getByRole('combobox', { name: 'Model' }), 'gemini-pro');
    await user.click(screen.getByRole('button', { name: 'Save now' }));
    await waitFor(() =>
      expect(lastPatch('n2')).toEqual({
        config: { prompt: 'Summarize the clip', model: 'gemini-pro' },
      }),
    );

    // 3. probe: its media input reads the video the first step fetched.
    await addFromPalette(user, 'Inspect media');
    const dialog = await screen.findByRole('dialog', { name: 'Add step: Inspect media' });
    expect(dialog.querySelector('textarea')).toBeNull();
    await user.selectOptions(
      within(dialog).getByRole('combobox', { name: /Media file/ }),
      '1:video',
    );
    await user.click(within(dialog).getByRole('button', { name: 'Add step' }));
    await waitFor(() =>
      expect(writes(calls).filter((call) => call.method === 'POST')).toHaveLength(3),
    );

    // Three adds; the type and the file reference came from the dialog, the rest from forms and the pin control.
    expect(
      writes(calls)
        .filter((call) => call.method === 'POST')
        .map((call) => [call.path, call.body]),
    ).toEqual([
      [`${WORKFLOW_PATH}/steps`, { type: 'fetch_video' }],
      [`${WORKFLOW_PATH}/steps`, { type: 'llm.text' }],
      [
        `${WORKFLOW_PATH}/steps`,
        {
          type: 'probe',
          config: {
            outputInputs: [
              { stepOrder: 1, outputName: 'video', inputKey: 'media', optional: true },
            ],
          },
        },
      ],
    ]);

    // No JSON editor was opened, and the estimate lines and the total follow the pin.
    expect(screen.getByRole('textbox', { name: 'Settings (JSON)' })).not.toBeVisible();
    expect(await screen.findByText('About 10 credits per run')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /Edit .*Generate text/ }));
    expect(await screen.findByText('About 8 credits per run')).toBeInTheDocument();
    expect(await screen.findByText('Estimate per run: about 18 credits')).toBeInTheDocument();
  }, 15_000);
});
