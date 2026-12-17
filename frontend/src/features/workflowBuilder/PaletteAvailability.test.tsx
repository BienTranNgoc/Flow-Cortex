import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { stubBuilderApi, writes } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const UNAVAILABLE = 'Not available on this server right now';

describe('palette availability', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  async function openPalette() {
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Add step' }));
    return { user, palette: await screen.findByRole('dialog', { name: 'Add a step' }) };
  }

  it('lists translate and tts as disabled with the text, and choosing one sends nothing', async () => {
    const { calls } = stubBuilderApi({
      steps: [{ id: 'a', type: 'echo', name: 'A' }],
      readiness: { ready: true, faults: [], unavailableTypes: ['translate', 'tts'] },
    });
    const { user, palette } = await openPalette();

    await waitFor(() => expect(within(palette).getAllByText(UNAVAILABLE)).toHaveLength(2));
    const translate = within(palette).getByRole('button', { name: /^Translate/ });
    expect(translate).toHaveAttribute('aria-disabled', 'true');
    translate.focus();
    await user.keyboard('{Enter}');
    await user.click(translate);

    expect(writes(calls)).toEqual([]);
  });

  it('disables no type before the readiness read has answered', async () => {
    stubBuilderApi({
      steps: [{ id: 'a', type: 'echo', name: 'A' }],
      override: (call) =>
        call.path === '/api/v1/workflows/w1/readiness' ? new Promise(() => undefined) : undefined,
    });
    const { palette } = await openPalette();

    expect(within(palette).queryByText(UNAVAILABLE)).toBeNull();
    expect(within(palette).getByRole('button', { name: /^Translate/ })).not.toHaveAttribute(
      'aria-disabled',
    );
  });

  it('with media off hides the remote types while translate stays listed and disabled', async () => {
    stubBuilderApi({
      steps: [{ id: 'a', type: 'echo', name: 'A' }],
      media: false,
      readiness: { ready: true, faults: [], unavailableTypes: ['translate'] },
    });
    const { palette } = await openPalette();

    await waitFor(() => expect(within(palette).getAllByText(UNAVAILABLE)).toHaveLength(1));
    expect(within(palette).getByRole('button', { name: /^Translate/ })).toHaveAttribute(
      'aria-disabled',
      'true',
    );
    expect(within(palette).queryByRole('button', { name: /^Generate video clip/ })).toBeNull();
    expect(within(palette).queryByRole('button', { name: /^Fetch video from a link/ })).toBeNull();
    expect(within(palette).queryByRole('button', { name: /^Inspect a video file/ })).toBeNull();
    expect(within(palette).queryByRole('button', { name: /^Burn in captions/ })).toBeNull();
  });

  it('lists llm.text, image.gen and the file-reading video ops, and marks an unavailable one', async () => {
    const { calls } = stubBuilderApi({
      steps: [{ id: 'a', type: 'echo', name: 'A' }],
      readiness: { ready: true, faults: [], unavailableTypes: ['llm.text'] },
    });
    const { palette } = await openPalette();

    const llm = await within(palette).findByRole('button', { name: /^Generate text with AI/ });
    await waitFor(() => expect(llm).toHaveAttribute('aria-disabled', 'true'));
    expect(within(palette).getByRole('button', { name: /^Generate images/ })).not.toHaveAttribute(
      'aria-disabled',
    );
    expect(
      within(palette).getByRole('button', { name: /^Inspect a video file/ }),
    ).toBeInTheDocument();
    expect(within(palette).getByRole('button', { name: /^Burn in captions/ })).toBeInTheDocument();

    await userEvent.click(llm);
    expect(writes(calls)).toEqual([]);
  });
});
