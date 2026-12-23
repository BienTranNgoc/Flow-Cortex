import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../../test/fakeApi';
import { ThreadPane } from '../ThreadPane';

const encoder = new TextEncoder();
const MESSAGES = 'GET /api/v1/chat/conversations/c1/messages';

interface Hub {
  push: (event: string, data: unknown) => void;
  stopRequests: string[];
  topics: string[];
  setMessages: (body: unknown[]) => void;
  messageLoads: () => number;
  /** The server ends the open stream. */
  drop: () => void;
}

/** A fetch that serves the thread and holds the hub stream open for the test to feed. */
function stubHub(
  initial: unknown[],
  streamStatus = 200,
  extraRoutes: Record<string, () => Response> = {},
): Hub {
  let controller!: ReadableStreamDefaultController<Uint8Array>;
  const hub: Hub = {
    push: (event, data) =>
      controller.enqueue(encoder.encode(`event: ${event}\ndata: ${JSON.stringify(data)}\n\n`)),
    stopRequests: [],
    topics: [],
    setMessages: (body) => {
      messages = body;
    },
    messageLoads: () => loads,
    drop: () => controller.close(),
  };
  let messages = initial;
  let loads = 0;
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: string, init?: RequestInit) => {
      const [path = '', query = ''] = input.split('?');
      const method = init?.method ?? 'GET';
      const extra = extraRoutes[`${method} ${path}`];
      if (extra) return extra();
      if (path === '/api/v1/realtime/stream') {
        hub.topics = new URLSearchParams(query).getAll('topic');
        if (streamStatus !== 200) return new Response(null, { status: streamStatus });
        const body = new ReadableStream<Uint8Array>({
          start(c) {
            controller = c;
          },
        });
        return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
      }
      if (`${method} ${path}` === MESSAGES) {
        loads += 1;
        return new Response(JSON.stringify(messages), { status: 200 });
      }
      if (method === 'POST' && path.endsWith('/stop')) {
        hub.stopRequests.push(path);
        return new Response(null, { status: 202 });
      }
      return new Response(JSON.stringify({ status: 404 }), { status: 404 });
    }),
  );
  return hub;
}

const USER = { id: 'u1', seq: 1, role: 'user', kind: 'text', body: 'Hi', status: 'done' };
const STREAMING = { id: 'a1', seq: 2, role: 'assistant', kind: 'text', body: '', status: 'streaming' };

function renderThread() {
  return renderRoute('/chat/:id', '/chat/c1', <ThreadPane conversationId="c1" chatEnabled />);
}

describe('ThreadPane stream', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('subscribes to the conversation topic and grows the answer from deltas, ignoring repeats', async () => {
    const hub = stubHub([USER, STREAMING]);
    renderThread();
    await waitFor(() => expect(hub.topics).toEqual(['chat:c1']));
    await screen.findByText('Writing…');

    await act(async () => {
      hub.push('chat.delta', { messageId: 'a1', offset: 0, text: 'Hello ' });
      hub.push('chat.delta', { messageId: 'a1', offset: 0, text: 'Hello ' });
      hub.push('chat.delta', { messageId: 'a1', offset: 6, text: 'world' });
    });

    expect(await screen.findByText('Hello world')).toBeInTheDocument();
  });

  it('shows the stored answer after chat.updated', async () => {
    const hub = stubHub([USER, STREAMING]);
    renderThread();
    await waitFor(() => expect(hub.topics).toEqual(['chat:c1']));
    await act(async () => {
      hub.push('chat.delta', { messageId: 'a1', offset: 0, text: 'Hel' });
    });
    await screen.findByText('Hel');

    hub.setMessages([USER, { ...STREAMING, body: 'Hello, stored.', status: 'done' }]);
    await act(async () => {
      hub.push('chat.updated', { messageId: 'a1' });
    });

    expect(await screen.findByText('Hello, stored.')).toBeInTheDocument();
    expect(screen.queryByText('Writing…')).not.toBeInTheDocument();
  });

  describe('conversation list refresh', () => {
    const listInvalidations = (spy: { mock: { calls: unknown[][] } }) =>
      spy.mock.calls.filter(
        ([filters]) => JSON.stringify((filters as { queryKey?: unknown }).queryKey) === '["chat","conversations"]',
      );

    it('invalidates the conversation views once when the answer leaves streaming', async () => {
      const hub = stubHub([USER, STREAMING]);
      const { queryClient } = renderThread();
      const invalidate = vi.spyOn(queryClient, 'invalidateQueries');
      await screen.findByText('Writing…');
      await waitFor(() => expect(hub.topics).toEqual(['chat:c1']));
      await act(async () => {
        hub.push('chat.updated', { messageId: 'a1' });
      });
      await waitFor(() => expect(hub.messageLoads()).toBe(2));
      expect(listInvalidations(invalidate)).toHaveLength(0);

      hub.setMessages([USER, { ...STREAMING, body: 'Done answer.', status: 'done' }]);
      await act(async () => {
        hub.push('chat.updated', { messageId: 'a1' });
      });
      await screen.findByText('Done answer.');

      await waitFor(() => expect(listInvalidations(invalidate)).toHaveLength(1));
      await act(async () => {
        hub.push('chat.updated', { messageId: 'a1' });
      });
      await waitFor(() => expect(hub.messageLoads()).toBe(4));
      expect(listInvalidations(invalidate)).toHaveLength(1);
    });

    it('does not invalidate when a finished thread is only reloaded', async () => {
      const hub = stubHub([USER, { ...STREAMING, body: 'Old answer.', status: 'done' }]);
      const { queryClient } = renderThread();
      const invalidate = vi.spyOn(queryClient, 'invalidateQueries');
      await screen.findByText('Old answer.');
      await waitFor(() => expect(hub.topics).toEqual(['chat:c1']));

      await act(async () => {
        hub.push('chat.updated', { messageId: 'a1' });
      });
      await waitFor(() => expect(hub.messageLoads()).toBe(2));

      expect(listInvalidations(invalidate)).toHaveLength(0);
    });
  });

  it('reloads the thread once when the stream reconnects and once on resync', async () => {
    vi.spyOn(Math, 'random').mockReturnValue(0);
    const hub = stubHub([USER]);
    renderThread();
    await screen.findByText('Hi');
    await waitFor(() => expect(hub.topics).toEqual(['chat:c1']));
    expect(hub.messageLoads()).toBe(1);

    await act(async () => {
      hub.drop();
    });
    await waitFor(() => expect(hub.messageLoads()).toBe(2));

    await act(async () => {
      hub.push('resync', {});
    });
    await waitFor(() => expect(hub.messageLoads()).toBe(3));
    vi.restoreAllMocks();
  });

  it('stops the answer being written and reloads the thread', async () => {
    const hub = stubHub([USER, STREAMING]);
    renderThread();
    await screen.findByText('Writing…');

    await userEvent.click(await screen.findByRole('button', { name: 'Stop' }));

    await waitFor(() => expect(hub.stopRequests).toEqual(['/api/v1/chat/conversations/c1/messages/a1/stop']));
  });

  it('reloads the thread on an interval while the stream cannot connect and an answer is still streaming', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      const hub = stubHub([USER, STREAMING], 429);
      renderThread();
      await screen.findByText('Writing…');
      const loadsBefore = hub.messageLoads();

      hub.setMessages([USER, { ...STREAMING, body: 'Stored answer.', status: 'done' }]);
      await act(async () => {
        await vi.advanceTimersByTimeAsync(5_100);
      });

      expect(await screen.findByText('Stored answer.')).toBeInTheDocument();
      expect(hub.messageLoads()).toBeGreaterThan(loadsBefore);
      const settledLoads = hub.messageLoads();
      await act(async () => {
        await vi.advanceTimersByTimeAsync(20_000);
      });
      expect(hub.messageLoads()).toBe(settledLoads);
    } finally {
      vi.useRealTimers();
    }
  });

  it('does not poll while the stream is open', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      const hub = stubHub([USER, STREAMING]);
      renderThread();
      await screen.findByText('Writing…');
      await waitFor(() => expect(hub.topics).toEqual(['chat:c1']));
      await act(async () => {
        await vi.advanceTimersByTimeAsync(2_000);
      });
      const loads = hub.messageLoads();

      await act(async () => {
        await vi.advanceTimersByTimeAsync(20_000);
      });

      expect(hub.messageLoads()).toBe(loads);
    } finally {
      vi.useRealTimers();
    }
  });

  it('keeps subscribing to an errored run card while a sibling clip is still running and updates to Stopped', async () => {
    let runBody = {
      id: 'run-err',
      workflowId: 'w-pv',
      status: 'error',
      steps: [
        {
          id: 's5',
          stepOrder: 5,
          type: 'generate_video',
          mode: 'remote',
          status: 'running',
          pickedUpAt: '2026-11-18T10:00:00Z',
          outputs: [],
        },
        {
          id: 's6',
          stepOrder: 6,
          type: 'generate_video',
          mode: 'remote',
          status: 'error',
          errorCode: 'provider_request_failed',
          outputs: [],
        },
      ],
    };
    const cardMsg = {
      id: 'c-msg',
      seq: 2,
      role: 'assistant',
      kind: 'run',
      body: '',
      payload: { runId: 'run-err' },
      status: 'done',
    };
    const hub = stubHub([USER, cardMsg], 200, {
      'GET /api/v1/runs/run-err': () => new Response(JSON.stringify(runBody), { status: 200 }),
    });
    renderThread();

    await screen.findByText(/Video clip 1: Running/);
    await screen.findByText(/Video clip 2: Error/);
    await waitFor(() => expect(hub.topics).toEqual(['chat:c1', 'run:run-err']));

    runBody = {
      ...runBody,
      steps: [
        {
          id: 's5',
          stepOrder: 5,
          type: 'generate_video',
          mode: 'remote',
          status: 'error',
          errorCode: 'sibling_failed',
          outputs: [],
        },
        runBody.steps[1]!,
      ],
    };
    await act(async () => {
      hub.push('run.updated', { runId: 'run-err' });
    });

    await screen.findByText(/Video clip 1: Stopped/);
    await waitFor(() => expect(hub.topics).toEqual(['chat:c1']));
  });

  describe('finished runs', () => {
    const FAILED_STEP = {
      id: 's1',
      stepOrder: 1,
      type: 'generate_script',
      mode: 'remote',
      status: 'error',
      errorCode: 'provider_busy',
      outputs: [],
      failure: { category: 'unavailable', source: 'provider', retryable: true, recovery: 'retry' },
    };
    const runMessage = (seq: number, runId: string) => ({
      id: `run-${seq}`,
      seq,
      role: 'assistant',
      kind: 'run',
      body: '',
      payload: { runId },
      status: 'done',
      createdAt: '2026-12-23T01:00:00Z',
    });
    const json = (body: unknown) => () => new Response(JSON.stringify(body), { status: 200 });

    /** A thread with one failed and one running run, both known to the run history. */
    function stubRuns() {
      const loads: Record<string, number> = { failed: 0, live: 0 };
      const steps: Record<string, object> = {
        failed: { id: 'failed', workflowId: 'w1', status: 'error', steps: [FAILED_STEP] },
        live: {
          id: 'live',
          workflowId: 'w1',
          status: 'running',
          steps: [{ ...FAILED_STEP, status: 'running', pickedUpAt: '2026-12-23T01:00:00Z' }],
        },
      };
      const load = (id: string) => () => {
        loads[id] = (loads[id] ?? 0) + 1;
        return json(steps[id])();
      };
      const listed = [
        { id: 'failed', status: 'error' },
        { id: 'live', status: 'running' },
      ];
      const hub = stubHub([USER, runMessage(2, 'failed'), runMessage(3, 'live')], 200, {
        'GET /api/v1/runs': json({ items: listed, page: 0, size: 100, total: 2 }),
        'GET /api/v1/capabilities': json({}),
        'GET /api/v1/runs/failed': load('failed'),
        'GET /api/v1/runs/live': load('live'),
        'POST /api/v1/runs/failed/steps/s1/retry': () => {
          steps.failed = { ...steps.live, id: 'failed' };
          return json(steps.failed)();
        },
      });
      return { hub, loads };
    }

    it('load their steps only when the card is opened, while a live run loads at once', async () => {
      const { hub, loads } = stubRuns();
      renderThread();

      expect(await screen.findByText(/: Running/)).toBeInTheDocument();
      expect(screen.getByText('Failed')).toBeInTheDocument();
      await waitFor(() => expect(hub.topics).toEqual(['chat:c1', 'run:live']));
      expect(loads.failed).toBe(0);

      const toggle = screen.getByRole('button', { name: 'Show steps' });
      expect(toggle).toHaveAttribute('aria-expanded', 'false');
      await userEvent.click(toggle);

      expect(await screen.findByText(/: Error/)).toBeInTheDocument();
      expect(loads.failed).toBe(1);
      expect(screen.getByRole('button', { name: 'Hide steps' })).toHaveAttribute('aria-expanded', 'true');
    });

    it('are followed live again after a retry in the card, also with its steps hidden', async () => {
      const { hub } = stubRuns();
      renderThread();
      await userEvent.click(await screen.findByRole('button', { name: 'Show steps' }));
      await userEvent.click(await screen.findByRole('button', { name: /^Retry this step/ }));
      await userEvent.click(screen.getByRole('button', { name: 'Run step again' }));

      await waitFor(() => expect(hub.topics).toEqual(['chat:c1', 'run:failed', 'run:live']));
      await userEvent.click(screen.getByRole('button', { name: 'Hide steps' }));
      const before = vi.mocked(fetch).mock.calls.filter(([url]) => url === '/api/v1/runs/failed').length;
      await act(async () => {
        hub.push('run.updated', { runId: 'failed' });
      });

      await waitFor(() =>
        expect(
          vi.mocked(fetch).mock.calls.filter(([url]) => url === '/api/v1/runs/failed').length,
        ).toBeGreaterThan(before),
      );
    });

    it('offer nothing once an edit replaced their card', async () => {
      const { hub } = stubRuns();
      renderThread();
      await userEvent.click(await screen.findByRole('button', { name: 'Show steps' }));
      await userEvent.click(await screen.findByRole('button', { name: /^Retry this step/ }));

      hub.setMessages([{ ...USER, id: 'u2', seq: 4, body: 'Something else' }]);
      await act(async () => {
        hub.push('chat.updated', { messageId: 'u2' });
      });

      expect(await screen.findByText('Something else')).toBeInTheDocument();
      expect(screen.queryByRole('region', { name: 'Run' })).not.toBeInTheDocument();
      expect(screen.queryByRole('button', { name: 'Run step again' })).not.toBeInTheDocument();
    });
  });
});
