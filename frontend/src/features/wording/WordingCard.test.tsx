import { setToken, type WordingPairResponse } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, settled, stubApi, type FakeReply, type Handler } from '../../test/fakeApi';
import { WordingCard } from './WordingCard';

const SUGGESTIONS = 'GET /api/v1/runs/r1/wording-suggestions';
const SAVE = 'POST /api/v1/dub-rules';
const DELETE = 'DELETE /api/v1/dub-rules/d1';
const REMEMBERED = 'Remembered. Used in videos you start from now on.';
const REPLACED = 'Replaced. Used in videos you start from now on.';
const DECLINED = "Okay, we won't suggest this again.";

function pair(overrides: Partial<WordingPairResponse> = {}): WordingPairResponse {
  return { zh: '家人们', vi: 'cả nhà ơi', current: null, declined: false, ...overrides };
}

function answer(status: string, ...pairs: WordingPairResponse[]): FakeReply {
  return { status: 200, body: { status, pairs } };
}

function stored(overrides: object = {}): FakeReply {
  return {
    status: 200,
    body: {
      id: 'd1',
      zh: '家人们',
      vi: 'cả nhà ơi',
      declined: false,
      createdAt: '2026-12-23T12:00:00Z',
      ...overrides,
    },
  };
}

function refusal(status: number, extra: object = {}): FakeReply {
  return { status, body: { status, ...extra } };
}

function open(suggestions: Handler, extra: Record<string, Handler> = {}) {
  const calls = stubApi({ [SUGGESTIONS]: suggestions, ...extra });
  return { calls, ...renderRoute('/', '/', <WordingCard runId="r1" />) };
}

const button = (name: string) => screen.getByRole('button', { name });
const sent = (calls: { method: string; body: unknown }[]) =>
  calls.filter((call) => call.method !== 'GET').map((call) => call.body ?? call.method);

describe('WordingCard', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it.each<[string, FakeReply]>([
    ['there is nothing to suggest', answer('none')],
    ['the suggestions cannot be read', refusal(500)],
  ])('shows nothing when %s', async (_, reply) => {
    const { calls, container, queryClient } = open(reply);

    await waitFor(() => expect(calls).toHaveLength(1));
    await settled(queryClient);
    expect(container).toBeEmptyDOMElement();
  });

  it('looks until the pairs arrive, announces them in the same place and leaves the focus alone', async () => {
    let reply = answer('looking');
    const { calls } = open(() => reply);

    const status = await screen.findByText('Looking for wording to remember…');
    expect(status).toHaveAttribute('role', 'status');
    reply = answer('ready', pair());

    expect(
      await screen.findByRole(
        'heading',
        { name: 'Remember for your next videos?' },
        { timeout: 4000 },
      ),
    ).toBeInTheDocument();
    expect(status).toBeInTheDocument();
    expect(status).toHaveTextContent('Remember for your next videos?');
    expect(screen.getByRole('listitem')).toHaveTextContent('家人们 → cả nhà ơi');
    expect(
      screen.getByText('Only this short phrase is saved. Only you can see it.'),
    ).toBeInTheDocument();
    expect(button('Remember')).toHaveAccessibleDescription('家人们 → cả nhà ơi');
    expect(document.body).toHaveFocus();
    expect(calls).toHaveLength(2);
  });

  it.each<[string, FakeReply, string]>([
    ['no pair passed', answer('ready'), 'No reusable wording found in your edits.'],
    [
      'the AI failed',
      answer('failed'),
      "Couldn't suggest wording this time. Your video is not affected.",
    ],
  ])('says so and links to the page when %s', async (_, reply, text) => {
    open(reply);

    expect(await screen.findByText(text)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Add it yourself' })).toHaveAttribute(
      'href',
      '/wording-memory',
    );
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
  });

  it('remembers a pair once for a double click, and undoes it', async () => {
    const user = userEvent.setup();
    let reply: (value: FakeReply) => void = () => {};
    const { calls } = open(answer('ready', pair()), {
      [SAVE]: () => new Promise<FakeReply>((resolve) => (reply = resolve)),
      [DELETE]: { status: 204 },
    });

    await user.dblClick(await screen.findByRole('button', { name: 'Remember' }));
    expect(await screen.findByRole('button', { name: 'Saving…' })).toHaveAttribute(
      'aria-disabled',
      'true',
    );
    expect(button("Don't remember")).toHaveAttribute('aria-disabled', 'true');
    reply(stored());

    expect(await screen.findByText(REMEMBERED)).toHaveAttribute('role', 'status');
    expect(screen.queryByRole('button', { name: "Don't remember" })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open Wording memory' })).toHaveAttribute(
      'href',
      '/wording-memory',
    );
    expect(within(screen.getByRole('listitem')).getByText('家人们').parentElement).toHaveFocus();

    await user.click(button('Undo'));
    expect(await screen.findByText('Undone. Nothing changed in your memory.')).toBeInTheDocument();
    expect(button('Remember')).toBeInTheDocument();
    expect(sent(calls)).toEqual([{ zh: '家人们', vi: 'cả nhà ơi' }, 'DELETE']);
  });

  it('declines a pair and undoes that', async () => {
    const user = userEvent.setup();
    const { calls } = open(answer('ready', pair()), {
      [SAVE]: stored({ declined: true }),
      [DELETE]: { status: 204 },
    });

    await user.click(await screen.findByRole('button', { name: "Don't remember" }));
    expect(await screen.findByText(DECLINED)).toBeInTheDocument();
    await user.click(button('Undo'));

    expect(await screen.findByRole('button', { name: "Don't remember" })).toBeInTheDocument();
    expect(sent(calls)).toEqual([{ zh: '家人们', vi: 'cả nhà ơi', declined: true }, 'DELETE']);
  });

  it('replaces another remembered wording, and Undo brings the earlier one back', async () => {
    const user = userEvent.setup();
    const { calls } = open(answer('ready', pair({ vi: 'mọi người ơi', current: 'cả nhà ơi' })), {
      [SAVE]: stored(),
    });

    expect(await screen.findByText(/Now remembered:/)).toHaveTextContent(
      'Now remembered: cả nhà ơi',
    );
    expect(button('Keep current')).toBeInTheDocument();
    await user.click(button('Replace'));
    expect(await screen.findByText(REPLACED)).toBeInTheDocument();
    await user.click(button('Undo'));

    expect(await screen.findByText(/Now remembered:/)).toHaveTextContent(
      'Now remembered: cả nhà ơi',
    );
    expect(sent(calls)).toEqual([
      { zh: '家人们', vi: 'mọi người ơi', replace: true },
      { zh: '家人们', vi: 'cả nhà ơi', replace: true },
    ]);
  });

  it('keeps the current wording by declining only the new one', async () => {
    const user = userEvent.setup();
    const { calls } = open(answer('ready', pair({ vi: 'mọi người ơi', current: 'cả nhà ơi' })), {
      [SAVE]: stored({ vi: 'mọi người ơi', declined: true }),
    });

    await user.click(await screen.findByRole('button', { name: 'Keep current' }));

    expect(await screen.findByText(DECLINED)).toBeInTheDocument();
    expect(sent(calls)).toEqual([{ zh: '家人们', vi: 'mọi người ơi', declined: true }]);
  });

  it('turns the second pair of one phrase into a replacement once the first is remembered', async () => {
    const user = userEvent.setup();
    open(answer('ready', pair(), pair({ vi: 'mọi người ơi' })), { [SAVE]: stored() });

    await user.click((await screen.findAllByRole('button', { name: 'Remember' }))[0]!);
    await screen.findByText(REMEMBERED);
    const [first, second] = screen.getAllByRole('listitem');
    expect(second).toHaveTextContent('Now remembered: cả nhà ơi');
    await user.click(within(second!).getByRole('button', { name: 'Replace' }));

    expect(await within(second!).findByText(REPLACED)).toBeInTheDocument();
    expect(first).toHaveTextContent('Now remembered: mọi người ơi');
    expect(within(first!).queryByText(REMEMBERED)).not.toBeInTheDocument();
  });

  it('says nothing was remembered when saving fails, and tries again from the same button', async () => {
    const user = userEvent.setup();
    let reply = refusal(500);
    open(answer('ready', pair()), { [SAVE]: () => reply });

    await user.click(await screen.findByRole('button', { name: 'Remember' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(
      "Couldn't save. Nothing was remembered.",
    );
    expect(button('Try again')).toHaveFocus();
    reply = stored();
    await user.click(button('Try again'));

    expect(await screen.findByText(REMEMBERED)).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('keeps the decision and says so when it cannot be undone', async () => {
    const user = userEvent.setup();
    open(answer('ready', pair()), { [SAVE]: stored(), [DELETE]: refusal(500) });

    await user.click(await screen.findByRole('button', { name: 'Remember' }));
    await user.click(await screen.findByRole('button', { name: 'Undo' }));

    expect(await screen.findByRole('alert')).toHaveTextContent("Couldn't undo.");
    expect(screen.getByText(REMEMBERED)).toBeInTheDocument();
    expect(button('Undo')).toBeInTheDocument();
  });

  it('says the memory is full and links to it', async () => {
    const user = userEvent.setup();
    open(answer('ready', pair()), { [SAVE]: refusal(422, { code: 'MEMORY_FULL' }) });

    await user.click(await screen.findByRole('button', { name: 'Remember' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Your memory is full (200). Delete one to add another.',
    );
    expect(screen.getByRole('link', { name: 'Open Wording memory' })).toBeInTheDocument();
    expect(button('Remember')).toBeInTheDocument();
  });

  it('offers to replace a wording that was remembered in another tab meanwhile', async () => {
    const user = userEvent.setup();
    let current: string | null = null;
    open(() => answer('ready', pair({ current })), {
      [SAVE]: () => {
        current = 'mọi người ơi';
        return refusal(409, { detail: 'Already remembered as "mọi người ơi".' });
      },
    });

    await user.click(await screen.findByRole('button', { name: 'Remember' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Already remembered as "mọi người ơi".',
    );
    expect(await screen.findByRole('button', { name: 'Replace' })).toBeInTheDocument();
  });

  it.each<[string, WordingPairResponse, string]>([
    ['remembered', pair({ current: 'cả nhà ơi' }), REMEMBERED],
    ['declined', pair({ declined: true }), DECLINED],
  ])('shows a pair %s before a reload without Undo', async (_, decided, text) => {
    open(answer('ready', decided));

    expect(await screen.findByText(text)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open Wording memory' })).toBeInTheDocument();
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
  });
});
