import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { problem, stubBuilderApi, WORKFLOW_PATH, writes } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const ref = (stepOrder: number, outputName: string, inputKey: string, optional = false) => ({
  stepOrder,
  outputName,
  inputKey,
  optional,
});

const FETCHES = [
  { id: 'a', type: 'fetch_video', name: 'Fetch A', mode: 'remote' as const },
  { id: 'b', type: 'fetch_video', name: 'Fetch B', mode: 'remote' as const },
];

function open() {
  renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
  return userEvent.setup();
}

const save = () => screen.getByRole('button', { name: 'Save now' });

describe('step panel: file references', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  it('changing the source sends one PATCH whose outputInputs holds only the new item', async () => {
    const { calls } = stubBuilderApi({
      steps: [
        ...FETCHES,
        {
          id: 'c',
          type: 'flip',
          name: 'Flip it',
          config: { outputInputs: [ref(1, 'video', 'video')] },
        },
      ],
    });
    const user = open();

    await user.click(await screen.findByRole('button', { name: 'Edit Flip it' }));
    const select = await screen.findByRole('combobox', { name: /Video.*required/ });
    expect(select).toHaveValue('1:video');
    // Opening the panel changes nothing.
    expect(writes(calls)).toHaveLength(0);

    await user.selectOptions(select, '2:video');
    await user.click(save());

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]).toMatchObject({
      method: 'PATCH',
      path: `${WORKFLOW_PATH}/steps/c`,
      body: { config: { outputInputs: [ref(2, 'video', 'video')] } },
    });
  });

  it('lists only the steps before the open step', async () => {
    stubBuilderApi({
      steps: [
        FETCHES[0] as (typeof FETCHES)[number],
        {
          id: 'c',
          type: 'flip',
          name: 'Flip it',
          config: { outputInputs: [ref(1, 'video', 'video')] },
        },
        FETCHES[1] as (typeof FETCHES)[number],
      ],
    });
    const user = open();

    await user.click(await screen.findByRole('button', { name: 'Edit Flip it' }));
    const select = await screen.findByRole('combobox', { name: /Video.*required/ });

    expect(
      within(select)
        .getAllByRole('option')
        .map((option) => option.textContent),
    ).toEqual(['Choose a source file', 'Step 1 · Fetch A → Video']);
  });

  it('keeps a legacy output name on another field edit and marks it', async () => {
    const stale = ref(1, 'source_video', 'image');
    const { calls } = stubBuilderApi({
      steps: [
        { id: 'a', type: 'fetch_video', name: 'Fetch A', mode: 'remote' },
        { id: 'b', type: 'still', name: 'Still', config: { outputInputs: [stale] } },
      ],
    });
    const user = open();

    await user.click(await screen.findByRole('button', { name: 'Edit Still' }));
    const select = await screen.findByRole('combobox', { name: /Image/ });
    expect(select).toHaveAttribute('aria-invalid', 'true');
    expect(select).toHaveValue('1:source_video');

    const duration = screen.getByRole('textbox', { name: 'Duration sec' });
    await user.clear(duration);
    await user.type(duration, '2');
    await user.click(save());

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]?.body).toEqual({ config: { durationSec: 2, outputInputs: [stale] } });
  });

  it('keeps an item for an unknown key on another source edit', async () => {
    const stray = ref(1, 'video', 'zz_old');
    const { calls } = stubBuilderApi({
      steps: [
        ...FETCHES,
        {
          id: 'c',
          type: 'flip',
          name: 'Flip it',
          config: { outputInputs: [ref(1, 'video', 'video'), stray] },
        },
      ],
    });
    const user = open();

    await user.click(await screen.findByRole('button', { name: 'Edit Flip it' }));
    await user.selectOptions(await screen.findByRole('combobox', { name: /Video/ }), '2:video');
    await user.click(save());

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]?.body).toEqual({
      config: { outputInputs: [ref(2, 'video', 'video'), stray] },
    });
  });

  it('shows no section for a step type with undeclared slots and keeps its outputInputs', async () => {
    const kept = [ref(1, 'video', 'whatever')];
    const { calls } = stubBuilderApi({
      steps: [
        FETCHES[0] as (typeof FETCHES)[number],
        { id: 'g', type: 'generate_video', name: 'Gen', config: { outputInputs: kept } },
      ],
    });
    const user = open();

    await user.click(await screen.findByRole('button', { name: 'Edit Gen' }));
    await screen.findByRole('textbox', { name: 'Prompt suffix' });
    expect(screen.queryByRole('group', { name: 'Files from earlier steps' })).toBeNull();

    await user.type(screen.getByRole('textbox', { name: 'Prompt suffix' }), 'x');
    await user.click(save());

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]?.body).toEqual({
      config: { promptSuffix: 'x', outputInputs: kept },
    });
  });

  it('does not send while a required slot is empty, and says so', async () => {
    const { calls } = stubBuilderApi({
      steps: [...FETCHES, { id: 'c', type: 'flip', name: 'Flip it' }],
    });
    const user = open();

    await user.click(await screen.findByRole('button', { name: 'Edit Flip it' }));
    const select = await screen.findByRole('combobox', { name: /Video/ });

    expect(select).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByText("Choose a file for 'Video'")).toBeInTheDocument();
    expect(save()).toBeDisabled();
    expect(writes(calls)).toHaveLength(0);
  });

  it('shows a refusal of the file references under their row in the UI language', async () => {
    stubBuilderApi({
      steps: [
        ...FETCHES,
        {
          id: 'c',
          type: 'flip',
          name: 'Flip it',
          config: { outputInputs: [ref(1, 'video', 'video')] },
        },
      ],
      override: (call) =>
        call.method === 'PATCH' && call.path === `${WORKFLOW_PATH}/steps/c`
          ? problem(400, {
              errors: {
                'steps[2].config':
                  "outputInputs reads 'video' from step 1, which records only: audio",
              },
            })
          : undefined,
    });
    const user = open();

    await user.click(await screen.findByRole('button', { name: 'Edit Flip it' }));
    await user.selectOptions(await screen.findByRole('combobox', { name: /Video/ }), '2:video');
    await user.click(save());

    const select = screen.getByRole('combobox', { name: /Video/ });
    await waitFor(() => expect(select.getAttribute('aria-describedby')).toBeTruthy());
    const message = document.getElementById(
      (select.getAttribute('aria-describedby') as string).split(' ')[0] as string,
    );
    expect(message).toHaveTextContent('no longer produced by step 1');
    expect(document.body.textContent).not.toMatch(/records only/);
  });
});

describe('add dialog: file references from the page', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  async function pick(user: ReturnType<typeof userEvent.setup>, label: string) {
    await user.click(await screen.findByRole('button', { name: 'Add step' }));
    const palette = screen.getByRole('dialog', { name: 'Add a step' });
    await user.click(await within(palette).findByRole('button', { name: label }));
  }

  it('leaves a required select empty when two sources fit, and sends nothing until one is chosen', async () => {
    const { calls } = stubBuilderApi({ steps: FETCHES });
    const user = open();

    await pick(user, 'Flip video');
    const dialog = await screen.findByRole('dialog', { name: 'Add step: Flip video' });
    const select = within(dialog).getByRole('combobox', { name: /Video/ });
    expect(select).toHaveValue('');

    await user.click(within(dialog).getByRole('button', { name: 'Add step' }));
    expect(writes(calls)).toHaveLength(0);
    await waitFor(() => expect(select).toHaveFocus());
    expect(select).toHaveAttribute('aria-invalid', 'true');

    await user.selectOptions(select, '2:video');
    await user.click(within(dialog).getByRole('button', { name: 'Add step' }));

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]?.body).toEqual({
      type: 'flip',
      config: { outputInputs: [ref(2, 'video', 'video')] },
    });
  });

  it('opens a dialog with the add-a-step line and a disabled confirm when no source exists', async () => {
    const { calls } = stubBuilderApi({ steps: [{ id: 'a', type: 'llm.text', name: 'Write' }] });
    const user = open();

    await pick(user, 'Take a still frame');
    const dialog = await screen.findByRole('dialog', { name: 'Add step: Take a still frame' });

    expect(
      within(dialog).getByText('Add a step that downloads or receives an image first.'),
    ).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Add step' })).toBeDisabled();
    expect(writes(calls)).toHaveLength(0);
  });

  it('adds a probe, whose only slot is optional, as one POST without a config key', async () => {
    const { calls } = stubBuilderApi({ steps: [{ id: 'a', type: 'echo', name: 'Say hi' }] });
    const user = open();

    await pick(user, 'Inspect media');
    const dialog = await screen.findByRole('dialog', { name: 'Add step: Inspect media' });
    // Its only slot is optional with a run upload, so nothing blocks the add.
    await user.click(within(dialog).getByRole('button', { name: 'Add step' }));

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]?.body).toEqual({ type: 'probe' });
  });
});

describe('palette: the 11 file-reading ops', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  it('keeps an existing still step editable with media off', async () => {
    stubBuilderApi({
      media: false,
      steps: [
        { id: 'a', type: 'ingest_image', name: 'Photo' },
        {
          id: 'b',
          type: 'still',
          name: 'Still',
          config: { outputInputs: [ref(1, 'image', 'image')] },
        },
      ],
    });
    const user = open();

    await user.click(await screen.findByRole('button', { name: 'Edit Still' }));

    expect(await screen.findByRole('combobox', { name: /Image.*required/ })).toHaveValue('1:image');
  });
});
