import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type RecordedCall } from '../../../test/fakeApi';
import { useMessages } from '../useConversations';
import { ScriptCard } from './ScriptCard';
import { SCRIPT_PAYLOAD, scriptMessage } from './scriptFixtures';
import { readScriptCard } from './scriptModel';

const THREAD = '/api/v1/chat/conversations/c1';

/** The card as the thread shows it: fed by the messages query. */
function Harness({ answering }: Readonly<{ answering: boolean }>) {
  const card = readScriptCard(useMessages('c1').data?.[0]?.payload);
  if (card === null) return null;
  return (
    <ScriptCard
      conversationId="c1"
      messageId="m1"
      card={card}
      answering={answering}
      writingScript={answering}
    />
  );
}

/** A server that holds one card message and applies saves and parking to it. */
function serve(change: object = {}) {
  let message = scriptMessage(change);
  const calls: RecordedCall[] = stubApi({
    [`GET ${THREAD}/messages`]: () => ({ status: 200, body: [message] }),
    [`PUT ${THREAD}/cards/m1/script`]: () => {
      const body = calls.at(-1)?.body as { revision: number };
      message = scriptMessage({ ...message.payload, ...body, revision: body.revision + 1 });
      return { status: 200, body: message };
    },
    [`PUT ${THREAD}/cards/m1/parked`]: () => {
      const { parked } = calls.at(-1)?.body as { parked: boolean };
      message = scriptMessage({ ...message.payload, state: parked ? 'parked' : 'pending' });
      return { status: 200, body: message };
    },
  });
  return calls;
}

async function renderCard(change: object = {}, answering = false) {
  const calls = serve(change);
  renderRoute('/chat/:id', '/chat/c1', <Harness answering={answering} />);
  await screen.findByRole('region', { name: 'Video script' });
  return calls;
}

const button = (name: string | RegExp) => screen.getByRole('button', { name });
const openScene = (n: number) => userEvent.click(button(`Edit scene ${n}`));
const lastSave = (calls: RecordedCall[]) =>
  calls.filter((call) => call.path.endsWith('/script')).at(-1)?.body;

describe('ScriptCard', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('shows the title, voice, scenes and the reminder', async () => {
    await renderCard();

    expect(screen.getByRole('heading', { level: 3 })).toHaveTextContent('Morning coffee');
    expect(screen.getByRole('radio', { name: 'Female' })).toBeChecked();
    expect(screen.getByText(/Vertical 9:16 · 2 scenes/)).toBeInTheDocument();
    expect(screen.getByText('Open from 6 every morning.')).toBeInTheDocument();
    expect(screen.getByText(/check the price, address/)).toBeInTheDocument();
  });

  it('saves an edited title and narration by itself', async () => {
    const calls = await renderCard();

    await userEvent.click(button('Edit title'));
    await userEvent.type(screen.getByLabelText('Video title'), '!');
    await openScene(2);
    await userEvent.type(screen.getByLabelText('Narration'), ' Yes.');

    expect(await screen.findByText('Saved', undefined, { timeout: 3000 })).toBeInTheDocument();
    expect(lastSave(calls)).toMatchObject({
      title: 'Morning coffee!',
      scenes: [{ id: 's1' }, { id: 's2', narration: 'Slow drip coffee. Yes.' }],
    });
  });

  it('keeps the description and the photo when the source is switched', async () => {
    await renderCard();
    await openScene(2);

    await userEvent.click(screen.getByRole('radio', { name: 'Your photo' }));
    expect(screen.getByRole('radio', { name: 'stall.jpg' })).toBeChecked();
    await userEvent.click(screen.getByRole('radio', { name: 'AI draws it' }));

    expect(screen.getByLabelText('Describe the picture')).toHaveValue('A filter over a glass');
  });

  it('removes and restores a scene by keyboard, keeping the focus', async () => {
    await renderCard();

    button('Edit scene 2').focus();
    await userEvent.keyboard('{Enter}');
    expect(button('Close scene 2')).toHaveFocus();
    button('Delete scene').focus();
    await userEvent.keyboard('{Enter}');
    expect(button('Undo')).toHaveFocus();
    expect(screen.queryByText('Slow drip coffee.')).not.toBeInTheDocument();
    await userEvent.keyboard('{Enter}');

    expect(button('Edit scene 2')).toHaveFocus();
    expect(screen.getByText('Slow drip coffee.')).toBeInTheDocument();
  });

  it('reorders a scene, keeps the focus on the button and says the new place', async () => {
    await renderCard();
    await openScene(2);

    button('Move up').focus();
    await userEvent.keyboard('{Enter}');

    expect(button('Move up')).toHaveFocus();
    expect(button('Move up')).toHaveAttribute('aria-disabled', 'true');
    expect(screen.getByRole('status')).toHaveTextContent('Moved to position 1.');
    const first = screen.getAllByRole('listitem')[0]!;
    expect(within(first).getByText('Slow drip coffee.', { selector: 'p' })).toBeInTheDocument();
  });

  it('adds scenes up to six, focuses the new narration and says why it stops', async () => {
    await renderCard();
    const add = button('Add scene');

    await userEvent.click(add);
    expect(screen.getByLabelText('Narration')).toHaveFocus();
    expect(screen.getByLabelText('Narration')).toHaveAttribute('aria-invalid', 'true');
    for (let i = 0; i < 3; i++) await userEvent.click(add);

    expect(add).toHaveAttribute('aria-disabled', 'true');
    expect(screen.getByText('At most 6 scenes per video.')).toBeInTheDocument();
  });

  it('does not remove the only scene and says why', async () => {
    await renderCard({ scenes: SCRIPT_PAYLOAD.scenes.slice(0, 1) });
    await openScene(1);

    expect(button('Delete scene')).toHaveAttribute('aria-disabled', 'true');
    expect(screen.getByText('A video needs at least 1 scene.')).toBeInTheDocument();
    await userEvent.click(button('Delete scene'));
    expect(screen.getByText('Open from 6 every morning.', { selector: 'p' })).toBeInTheDocument();
  });

  it('marks what a scene is missing or has too much of', async () => {
    await renderCard({
      scenes: [
        { id: 's1', narration: '', source: 'ai', picture: '' },
        { id: 's2', narration: 'a'.repeat(301), source: 'ai', picture: 'A cup' },
      ],
    });

    expect(screen.getByText('Needs narration')).toBeInTheDocument();
    expect(screen.getByText('Scene 1 has no picture description.')).toBeInTheDocument();
    expect(screen.getByText(/scene 2 has 301 characters/)).toBeInTheDocument();
  });

  it('leads from an assumption to its scene and drops it with its words', async () => {
    await renderCard();

    await userEvent.click(button('Edit in scene 1'));
    const narration = screen.getByLabelText('Narration');
    expect(narration).toHaveFocus();
    await userEvent.clear(narration);
    await userEvent.type(narration, 'Come by early.');

    expect(screen.queryByText('The stall opens at 6.')).not.toBeInTheDocument();
    expect(screen.getByText(/check the price, address/)).toBeInTheDocument();
  });

  it('warns again when a deleted scene comes back', async () => {
    const calls = await renderCard();
    await openScene(1);
    await userEvent.click(button('Delete scene'));
    expect(screen.queryByText('The stall opens at 6.')).not.toBeInTheDocument();
    await waitFor(() => expect(lastSave(calls)).toBeDefined(), { timeout: 3000 });

    await userEvent.click(button('Undo'));
    expect(screen.getByText('The stall opens at 6.')).toBeInTheDocument();
  });

  it('makes room for another photo when the card holds ten', async () => {
    const photos = Array.from({ length: 10 }, (_, i) => ({
      uploadId: `u${i + 1}`,
      fileName: `p${i + 1}.jpg`,
    }));
    await renderCard({ photos });
    await openScene(1);
    expect(screen.queryByLabelText('Attach another photo')).not.toBeInTheDocument();
    expect(screen.getByText(/holds up to 10 photos/)).toBeInTheDocument();

    await userEvent.click(button('Take the chosen photo off the card'));

    expect(screen.getByLabelText('Attach another photo')).toBeInTheDocument();
    expect(screen.queryByRole('radio', { name: 'p1.jpg' })).not.toBeInTheDocument();
    expect(screen.getByText('Scene 1 has no photo.')).toBeInTheDocument();
    expect(button('Close scene 1')).toHaveFocus();
  });

  it('names what was asked for and is not available', async () => {
    await renderCard({
      notes: [
        { code: 'max_scenes', value: 10 },
        { code: 'MUSIC', value: null },
      ],
    });

    expect(screen.getByText(/You asked for 10 scenes/)).toBeInTheDocument();
    expect(screen.getByText(/Not available yet: background music\./)).toBeInTheDocument();
  });

  it('is set aside and brought back with its edits', async () => {
    const calls = await renderCard();
    await openScene(2);
    await userEvent.type(screen.getByLabelText('Narration'), ' Yes.');

    await userEvent.click(button('Not now'));
    const reopen = await screen.findByRole('button', { name: 'Reopen' });
    await waitFor(() => expect(reopen).toHaveFocus());
    expect(
      calls.filter((call) => call.method === 'PUT').map((call) => call.path.split('/').at(-1)),
    ).toEqual(['script', 'parked']);

    await userEvent.click(reopen);
    expect(
      await screen.findByText('Slow drip coffee. Yes.', { selector: 'p' }),
    ).toBeInTheDocument();
  });

  it('folds a replaced card to one line without controls', async () => {
    await renderCard({ state: 'replaced' });

    expect(screen.getByText('Replaced by a newer version')).toBeInTheDocument();
    expect(screen.getByText('Version 1')).toBeInTheDocument();
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
  });

  it('is read-only while an answer is written', async () => {
    await renderCard({}, true);
    await openScene(1);

    expect(screen.getByLabelText('Narration')).toHaveAttribute('readonly');
    expect(screen.getByRole('radio', { name: 'Male' })).toBeDisabled();
    expect(button('Add scene')).toBeDisabled();
    expect(button('Not now')).toBeDisabled();
    expect(screen.getByText('Nodi is writing a new version.')).toBeInTheDocument();
  });
});
