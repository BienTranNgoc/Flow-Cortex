import { setToken } from '@flow-cortex/api-client';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../../test/fakeApi';
import { jwt } from '../../../test/jwt';
import { clearChatStorage, readDraft, readQueue, writeDraft, writeQueue } from '../chatStorage';
import { ThreadPane } from '../ThreadPane';

const THREAD = '/api/v1/chat/conversations/c1/messages';

interface Row {
  id: string;
  seq: number;
  role: string;
  kind: string;
  body: string;
  status: string;
}

const row = (seq: number, role: string, body: string, status = 'done'): Row => ({
  id: `m${seq}`,
  seq,
  role,
  kind: 'text',
  body,
  status,
});

/** A server that starts one answer per send, refuses a send while one runs, and ends it when told to. */
function stubServer(initial: Row[]) {
  const state = {
    rows: initial,
    sent: [] as { text: string; key: string | null }[],
    refusal: null as { status: number; body: unknown } | null,
    /** Holds every send back until it settles. */
    beforeSend: undefined as Promise<void> | undefined,
  };
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: string, init?: RequestInit) => {
      const path = input.split('?')[0] ?? input;
      const method = init?.method ?? 'GET';
      if (path === '/api/v1/realtime/stream') {
        return new Response(new ReadableStream(), { status: 200 });
      }
      if (path === THREAD && method === 'GET') {
        return new Response(JSON.stringify(state.rows), { status: 200 });
      }
      if (path === THREAD && method === 'POST') {
        await state.beforeSend;
        if (state.refusal) {
          return new Response(JSON.stringify(state.refusal.body), { status: state.refusal.status });
        }
        if (state.rows.some((item) => item.status === 'streaming')) {
          return new Response(JSON.stringify({ status: 409, code: 'chat-turn-in-progress' }), { status: 409 });
        }
        const { text } = JSON.parse(String(init?.body)) as { text: string };
        state.sent.push({ text, key: new Headers(init?.headers).get('Idempotency-Key') });
        const seq = state.rows.length + 1;
        state.rows = [...state.rows, row(seq, 'user', text), row(seq + 1, 'assistant', '', 'streaming')];
        return new Response(
          JSON.stringify({ userMessage: state.rows.at(-2), assistantMessageId: `m${seq + 1}` }),
          { status: 202 },
        );
      }
      return new Response(JSON.stringify({ status: 404 }), { status: 404 });
    }),
  );
  return state;
}

function renderThread() {
  const view = renderRoute('/chat/:id', '/chat/c1', <ThreadPane conversationId="c1" chatEnabled />);
  const endAnswer = async (server: ReturnType<typeof stubServer>, status: string) => {
    server.rows = server.rows.map((item) =>
      item.status === 'streaming' ? { ...item, status, body: status === 'failed' ? '' : 'Answer' } : item,
    );
    await view.queryClient.invalidateQueries({ queryKey: ['chat', 'messages', 'c1'] });
  };
  return { ...view, endAnswer };
}

const posts = () => vi.mocked(fetch).mock.calls.filter(([, init]) => init?.method === 'POST');
const queue = () => screen.getByRole('region', { name: /Waiting to send/ });
const queued = () => within(queue()).getAllByRole('listitem').map((item) => item.textContent);

async function enqueue(...texts: string[]) {
  const input = await screen.findByRole('textbox', { name: 'Message' });
  await screen.findByRole('button', { name: 'Add to queue' });
  for (const text of texts) await userEvent.type(input, `${text}{Enter}`);
}

const STREAMING = () => [row(1, 'user', 'Hi'), row(2, 'assistant', '', 'streaming')];

describe('send queue', () => {
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('queues while an answer streams and sends in order, one after each answer', async () => {
    const server = stubServer(STREAMING());
    const { endAnswer } = renderThread();
    await enqueue('one', 'two');

    expect(queued()).toHaveLength(2);
    expect(server.sent).toEqual([]);
    expect(screen.getByRole('textbox', { name: 'Message' })).toHaveValue('');

    await endAnswer(server, 'done');
    await waitFor(() => expect(queued()).toHaveLength(1));
    expect(server.sent.map((item) => item.text)).toEqual(['one']);

    await endAnswer(server, 'done');
    await waitFor(() => expect(server.sent.map((item) => item.text)).toEqual(['one', 'two']));
    await waitFor(() => expect(screen.queryByRole('region', { name: /Waiting/ })).not.toBeInTheDocument());
    expect(new Set(server.sent.map((item) => item.key)).size).toBe(2);
    expect(readQueue('c1')).toEqual([]);
  });

  it('removes a queued message and takes at most five', async () => {
    const server = stubServer(STREAMING());
    renderThread();
    await enqueue('a', 'b', 'c', 'd', 'e');

    const input = screen.getByRole('textbox', { name: 'Message' });
    expect(screen.getByText(/The queue holds at most 5 messages/)).toBeInTheDocument();
    await userEvent.type(input, 'f{Enter}');
    expect(queued()).toHaveLength(5);
    expect(input).toHaveValue('f');

    await userEvent.click(screen.getByRole('button', { name: 'Remove from queue: b' }));
    expect(readQueue('c1').map((item) => item.text)).toEqual(['a', 'c', 'd', 'e']);
    expect(server.sent).toEqual([]);
  });

  it('holds the queue back when the answer fails until the member continues', async () => {
    const server = stubServer(STREAMING());
    const { endAnswer } = renderThread();
    await enqueue('next');

    await endAnswer(server, 'failed');

    expect(await within(queue()).findByRole('alert')).toHaveTextContent('The last answer failed');
    expect(server.sent).toEqual([]);

    await userEvent.click(screen.getByRole('button', { name: 'Continue sending' }));
    await waitFor(() => expect(server.sent.map((item) => item.text)).toEqual(['next']));
  });

  it('keeps a refused message in the queue with the reason and does not send it again by itself', async () => {
    const server = stubServer(STREAMING());
    server.refusal = { status: 429, body: { status: 429, code: 'chat-quota', detail: 'Limit reached.' } };
    const { endAnswer } = renderThread();
    await enqueue('next');

    await endAnswer(server, 'done');

    expect(await within(queue()).findByRole('alert')).toHaveTextContent('Limit reached.');
    expect(posts()).toHaveLength(1);
    expect(queued()).toHaveLength(1);
  });

  it('sends a queue kept from before a reload with its stored key', async () => {
    writeQueue('c1', [{ key: 'kept-key', text: 'kept', attachments: [] }]);
    const server = stubServer([row(1, 'user', 'Hi'), row(2, 'assistant', 'Answer')]);
    renderThread();

    await waitFor(() => expect(server.sent).toEqual([{ text: 'kept', key: 'kept-key' }]));
  });

  it.each([
    ['another account signs in', () => setToken(jwt('b'), true)],
    ['the member signs out', () => setToken(null)],
  ])('stores and sends nothing more when %s while a message is on its way', async (_, leave) => {
    setToken(jwt('a'), true);
    writeQueue('c1', [
      { key: 'k1', text: 'first', attachments: [] },
      { key: 'k2', text: 'private to a', attachments: [] },
    ]);
    const server = stubServer([row(1, 'user', 'Hi'), row(2, 'assistant', 'Answer')]);
    let accept = () => {};
    server.beforeSend = new Promise<void>((resolve) => (accept = resolve));
    const { endAnswer } = renderThread();
    await waitFor(() => expect(posts()).toHaveLength(1));

    act(() => {
      leave();
      clearChatStorage();
    });
    accept();
    await waitFor(() => expect(server.sent.map((item) => item.text)).toEqual(['first']));
    await endAnswer(server, 'done');
    await waitFor(() => expect(screen.getAllByText('Answer')).toHaveLength(2));

    expect(Object.keys(window.sessionStorage).filter((key) => key.startsWith('chat:'))).toEqual([]);
    expect(posts()).toHaveLength(1);
  });
});

describe('composer draft', () => {
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('comes back when the conversation is opened again and is cleared on send', async () => {
    const server = stubServer([row(1, 'user', 'Hi'), row(2, 'assistant', 'Answer')]);
    const first = renderThread();
    await userEvent.type(await screen.findByRole('textbox', { name: 'Message' }), 'half written');
    first.unmount();

    renderThread();
    const input = await screen.findByRole('textbox', { name: 'Message' });
    expect(input).toHaveValue('half written');
    await screen.findByText('Answer');

    await userEvent.type(input, '{Enter}');
    await waitFor(() => expect(input).toHaveValue(''));
    expect(server.sent.map((item) => item.text)).toEqual(['half written']);
    expect(window.sessionStorage).toHaveLength(0);
  });

  it('of the next account is left alone when a send of the account before it ends', async () => {
    setToken(jwt('a'), true);
    const server = stubServer([row(1, 'user', 'Hi'), row(2, 'assistant', 'Answer')]);
    let accept = () => {};
    server.beforeSend = new Promise<void>((resolve) => (accept = resolve));
    renderThread();
    await screen.findByText('Answer');
    const input = screen.getByRole('textbox', { name: 'Message' });
    await userEvent.type(input, 'from a{Enter}');
    await waitFor(() => expect(posts()).toHaveLength(1));

    act(() => setToken(jwt('b'), true));
    writeDraft('c1', 'from b');
    accept();
    await waitFor(() => expect(input).toHaveValue(''));

    expect(readDraft('c1')).toBe('from b');
  });
});
