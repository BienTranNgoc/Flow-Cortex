import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import i18n from '../../lib/i18n';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { snapshotStepTypes, stubBuilderApi, writes, type StepSeed } from './builderTestKit';
import { stepTypeLabel } from './stepCatalog';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

/** The labels of the 11 video ops that read a file from an earlier step. */
const FILE_READING_LABELS = [
  'Burn in captions',
  'Remove overlays',
  'Join video clips',
  'Contact sheet',
  'Cut, effect or stabilize',
  'Detect shots',
  'Flip video',
  'Match colour grade',
  'Inspect a video file',
  'Reframe video',
  'Take a still frame',
];

function open() {
  return renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
}

async function openPalette(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole('button', { name: 'Add step' }));
  return screen.getByRole('dialog', { name: 'Add a step' });
}

const typeButtons = (dialog: HTMLElement) =>
  within(dialog)
    .getAllByRole('button')
    .filter((button) => button.className.includes('wb-palette__type'));

describe('step list and palette', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  it('writes a row with its order, name, type and remote mark', async () => {
    stubBuilderApi({
      steps: [
        { id: 'a', type: 'echo', name: 'Say hi' },
        { id: 'b', type: 'translate' },
        { id: 'c', type: 'probe', mode: 'remote' },
      ],
    });
    open();

    const rows = within(await screen.findByRole('list')).getAllByRole('listitem');
    expect(rows[0]).toHaveTextContent(/^1Say hiEcho/);
    // An unnamed step shows its type label as its name as well.
    expect(rows[1]).toHaveTextContent(/^2TranslateTranslate/);
    expect(within(rows[1] as HTMLElement).queryByText('Remote')).not.toBeInTheDocument();
    expect(within(rows[2] as HTMLElement).getByText('Remote')).toBeInTheDocument();
  });

  it('opens the palette from the empty state', async () => {
    stubBuilderApi({ steps: [] });
    open();
    const user = userEvent.setup();

    expect(await screen.findByText('This workflow has no steps yet.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Add step' }));

    expect(screen.getByRole('dialog', { name: 'Add a step' })).toBeVisible();
  });

  it('adds with only the type, selects the new row and focuses its name', async () => {
    const steps: StepSeed[] = [{ id: 'a', type: 'echo', name: 'Say hi' }];
    const { calls } = stubBuilderApi({ steps });
    open();
    const user = userEvent.setup();

    const dialog = await openPalette(user);
    await user.click(await within(dialog).findByRole('button', { name: 'Echo' }));

    const rows = await waitFor(() => {
      const found = within(screen.getByRole('list')).getAllByRole('listitem');
      expect(found).toHaveLength(2);
      return found;
    });
    expect(writes(calls).map(({ method, body }) => [method, body])).toEqual([
      ['POST', { type: 'echo' }],
    ]);
    expect(rows[1]).toHaveAttribute('aria-current', 'true');
    await waitFor(() => expect(screen.getByRole('textbox', { name: 'Name' })).toHaveFocus());
  });

  it('filters by label or key and announces the count', async () => {
    stubBuilderApi({ steps: [{ id: 'a' }] });
    open();
    const user = userEvent.setup();

    const dialog = await openPalette(user);
    await within(dialog).findByText('57 step types');
    await user.type(within(dialog).getByRole('searchbox', { name: 'Search step types' }), 'tts');

    expect(within(dialog).getByRole('status')).toHaveTextContent('1 step type');
    expect(typeButtons(dialog).map((button) => button.textContent)).toEqual(['Text to speech']);
  });

  it('lists 26 of 57 types while media is off, with no video op, document reader or export', async () => {
    stubBuilderApi({ media: false, steps: [{ id: 'a' }] });
    open();
    const user = userEvent.setup();

    const dialog = await openPalette(user);

    expect(await within(dialog).findByText('26 step types')).toBeInTheDocument();
    expect(within(dialog).queryByRole('button', { name: 'Fetch video from a link' })).toBeNull();
    for (const type of ['document.read', 'xlsx.export', 'docx.export', 'pdf.export', 'csv.export']) {
      const name = stepTypeLabel((key, options) => i18n.t(key, options), type);
      expect(within(dialog).queryByRole('button', { name })).toBeNull();
    }
    for (const name of FILE_READING_LABELS) {
      expect(within(dialog).queryByRole('button', { name })).toBeNull();
    }
    expect(within(dialog).getByRole('button', { name: 'Echo' })).toBeInTheDocument();
    // llm.text and image.gen run inline, so media off does not hide them.
    expect(
      within(dialog).getByRole('button', { name: 'Generate text with AI' }),
    ).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Generate images' })).toBeInTheDocument();
  });

  it('lists all 57 offered types while only ad video is off', async () => {
    stubBuilderApi({ adVideo: false, steps: [{ id: 'a' }] });
    open();
    const user = userEvent.setup();

    const dialog = await openPalette(user);

    expect(await within(dialog).findByText('57 step types')).toBeInTheDocument();
    expect(typeButtons(dialog)).toHaveLength(57);
  });

  it('lists llm.text, image.gen and the 11 file-reading video ops while media is on', async () => {
    stubBuilderApi({ steps: [{ id: 'a' }] });
    open();
    const user = userEvent.setup();

    const dialog = await openPalette(user);
    await within(dialog).findByText('57 step types');
    const labels = typeButtons(dialog).map((button) => button.textContent);

    expect(labels).toEqual(expect.arrayContaining(['Generate text with AI', 'Generate images']));
    expect(labels).toEqual(expect.arrayContaining(FILE_READING_LABELS));
  });

  it('adds llm.text at once with no config key, as it has no required field', async () => {
    const { calls } = stubBuilderApi({ steps: [{ id: 'a' }] });
    open();
    const user = userEvent.setup();

    const dialog = await openPalette(user);
    await user.click(await within(dialog).findByRole('button', { name: 'Generate text with AI' }));

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]?.body).toEqual({ type: 'llm.text' });
  });

  it('shows the loading state while the step types are read', async () => {
    stubBuilderApi({ steps: [{ id: 'a' }], stepTypes: 'pending' });
    open();
    const user = userEvent.setup();

    const dialog = await openPalette(user);

    expect(within(dialog).getByRole('status')).toHaveAttribute('aria-busy', 'true');
    expect(typeButtons(dialog)).toHaveLength(0);
  });

  it('shows an error line with Retry when the read failed, still offers the table types, and Retry reads again', async () => {
    const api = stubBuilderApi({ steps: [{ id: 'a' }], stepTypes: 'error' });
    open();
    const user = userEvent.setup();

    const dialog = await openPalette(user);
    expect(await within(dialog).findByText('57 step types')).toBeInTheDocument();
    expect(
      within(dialog).getByText(/Could not load the step types from the server/),
    ).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Echo' })).toBeInTheDocument();

    const before = api.calls.filter((call) => call.path === '/api/v1/step-types').length;
    api.state.stepTypes = snapshotStepTypes();
    await user.click(within(dialog).getByRole('button', { name: 'Retry' }));

    await waitFor(() =>
      expect(api.calls.filter((call) => call.path === '/api/v1/step-types').length).toBe(
        before + 1,
      ),
    );
    await waitFor(() =>
      expect(within(dialog).queryByText(/Could not load the step types/)).toBeNull(),
    );
  });

  it('adds a table type with an empty config while the read has failed', async () => {
    const { calls } = stubBuilderApi({ steps: [{ id: 'a' }], stepTypes: 'error' });
    open();
    const user = userEvent.setup();

    const dialog = await openPalette(user);
    await user.click(await within(dialog).findByRole('button', { name: 'Render video' }));

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]?.body).toEqual({ type: 'render_video' });
  });

  it('shows a skeleton and no type while the capabilities load', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    stubBuilderApi({
      steps: [{ id: 'a' }],
      override: async (call) => {
        if (call.path === '/api/v1/capabilities') await gate;
        return undefined;
      },
    });
    open();
    const user = userEvent.setup();

    const dialog = await openPalette(user);
    expect(within(dialog).getByRole('status')).toHaveAttribute('aria-busy', 'true');
    expect(typeButtons(dialog)).toHaveLength(0);

    await act(async () => {
      release();
    });
    expect(await within(dialog).findByText('57 step types')).toBeInTheDocument();
  });

  it('keeps a media step that is already in the workflow while media is off', async () => {
    stubBuilderApi({ media: false, steps: [{ id: 'p', type: 'probe', mode: 'remote' }] });
    open();

    expect(await screen.findByRole('button', { name: 'Edit Inspect media' })).toBeEnabled();
    expect(screen.getByRole('button', { name: 'Delete Inspect media' })).toBeEnabled();
  });
});
