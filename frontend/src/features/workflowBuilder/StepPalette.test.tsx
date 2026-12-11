import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { stubBuilderApi, writes, type StepSeed } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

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
    await within(dialog).findByText('26 step types');
    await user.type(within(dialog).getByRole('searchbox', { name: 'Search step types' }), 'tts');

    expect(within(dialog).getByRole('status')).toHaveTextContent('1 step type');
    expect(typeButtons(dialog).map((button) => button.textContent)).toEqual(['Text to speech']);
  });

  it('lists 13 of 26 types while media is off', async () => {
    stubBuilderApi({ media: false, steps: [{ id: 'a' }] });
    open();
    const user = userEvent.setup();

    const dialog = await openPalette(user);

    expect(await within(dialog).findByText('13 step types')).toBeInTheDocument();
    expect(within(dialog).queryByRole('button', { name: 'Fetch video from a link' })).toBeNull();
    expect(within(dialog).getByRole('button', { name: 'Echo' })).toBeInTheDocument();
  });

  it('lists all 26 types while only product video is off', async () => {
    stubBuilderApi({ productVideo: false, steps: [{ id: 'a' }] });
    open();
    const user = userEvent.setup();

    const dialog = await openPalette(user);

    expect(await within(dialog).findByText('26 step types')).toBeInTheDocument();
    expect(typeButtons(dialog)).toHaveLength(26);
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
    expect(await within(dialog).findByText('26 step types')).toBeInTheDocument();
  });

  it('keeps a media step that is already in the workflow while media is off', async () => {
    stubBuilderApi({ media: false, steps: [{ id: 'p', type: 'probe', mode: 'remote' }] });
    open();

    expect(await screen.findByRole('button', { name: 'Edit Inspect media' })).toBeEnabled();
    expect(screen.getByRole('button', { name: 'Delete Inspect media' })).toBeEnabled();
  });
});
