import { getToken, setToken } from '@flow-cortex/api-client';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { ReactNode } from 'react';
import { MemoryRouter } from 'react-router-dom';
import { writeDraft, writeQueue } from '../features/chat/chatStorage';
import { SupportWidget } from '../features/support/SupportWidget';
import { keepDubDraft, readDubDraft } from '../features/workflow/dubDraft';
import { stubApi } from '../test/fakeApi';
import { jwt } from '../test/jwt';
import { AccountCacheReset } from './AccountCacheReset';
import { useFeaturesQuery } from './useFeatures';

const chatEntries = () => Object.keys(window.sessionStorage).filter((key) => key.startsWith('chat:'));

const KEY = ['support', 'assistant', 'latest', 'member'];

function TopupsFlag() {
  const { data, isSuccess } = useFeaturesQuery();
  return (
    <p>
      topups {data?.simulatedTopups ? 'on' : 'off'}, {isSuccess ? 'read' : 'waiting'}
    </p>
  );
}

function renderReset(page?: ReactNode) {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={queryClient}>
      <AccountCacheReset />
      {page}
    </QueryClientProvider>,
  );
  return queryClient;
}

afterEach(() => {
  setToken(null);
  window.localStorage.clear();
  window.sessionStorage.clear();
  vi.unstubAllGlobals();
});

describe('AccountCacheReset', () => {
  it('drops every cached answer when the member signs out', () => {
    setToken(jwt('a'), true);
    const queryClient = renderReset();
    queryClient.setQueryData(KEY, { conversationId: 'c-a', messages: [] });

    act(() => setToken(null));

    expect(queryClient.getQueryData(KEY)).toBeUndefined();
  });

  it('empties the kept chat draft and the queue when the member signs out', () => {
    setToken(jwt('a'), true);
    renderReset();
    writeDraft('c1', 'half written');
    writeQueue('c1', [{ key: 'k1', text: 'waiting', attachments: [] }]);
    expect(chatEntries()).toHaveLength(2);

    act(() => setToken(null));

    expect(chatEntries()).toEqual([]);
  });

  it('keeps the unsent lines of a dub review when the session is lost, for the same member only', () => {
    setToken(jwt('a'), true);
    renderReset();
    keepDubDraft('t1', ['Xin chào']);

    act(() => setToken(null));
    expect(readDubDraft('t1', 1)).toBeNull();
    act(() => setToken(jwt('a', 2), true));
    expect(readDubDraft('t1', 1)).toEqual(['Xin chào']);

    act(() => setToken(null));
    act(() => setToken(jwt('b'), true));
    expect(readDubDraft('t1', 1)).toBeNull();
    act(() => setToken(jwt('a', 3), true));
    expect(readDubDraft('t1', 1)).toBeNull();
  });

  it('drops the cache when another account replaces the token', () => {
    setToken(jwt('a'), true);
    const queryClient = renderReset();
    queryClient.setQueryData(KEY, { conversationId: 'c-a', messages: [] });

    act(() => setToken(jwt('b'), true));

    expect(queryClient.getQueryData(KEY)).toBeUndefined();
  });

  it('keeps the cache when a refresh rotates the token of the same account', () => {
    setToken(jwt('a', 1), true);
    const queryClient = renderReset();
    queryClient.setQueryData(KEY, { conversationId: 'c-a', messages: [] });

    act(() => setToken(jwt('a', 2), true));

    expect(queryClient.getQueryData(KEY)).toEqual({ conversationId: 'c-a', messages: [] });
  });

  it('reads the features again when a guest signs in', async () => {
    stubApi({
      'GET /api/v1/features': () => ({
        status: 200,
        body: { simulatedTopups: getToken() !== null },
      }),
    });
    renderReset(<TopupsFlag />);
    expect(await screen.findByText('topups off, read')).toBeInTheDocument();

    act(() => setToken(jwt('a'), true));

    expect(await screen.findByText('topups on, read')).toBeInTheDocument();
  });

  it('drops the guest answer still on its way when the guest signs in', async () => {
    const replies: ((on: boolean) => void)[] = [];
    stubApi({
      'GET /api/v1/features': () =>
        new Promise((resolve) => {
          replies.push((on) => resolve({ status: 200, body: { simulatedTopups: on } }));
        }),
    });
    renderReset(<TopupsFlag />);
    await waitFor(() => expect(replies).toHaveLength(1));

    act(() => setToken(jwt('a'), true));
    await waitFor(() => expect(replies).toHaveLength(2));
    replies[1]?.(true);
    expect(await screen.findByText('topups on, read')).toBeInTheDocument();
    await act(async () => replies[0]?.(false));

    expect(screen.getByText('topups on, read')).toBeInTheDocument();
  });

  it('shows the guest features on a page that stays open when its token turns out dead', async () => {
    setToken(jwt('a'), true);
    stubApi({
      'GET /api/v1/features': () =>
        getToken() === null
          ? { status: 200, body: { simulatedTopups: false } }
          : { status: 401, body: { status: 401 } },
      'POST /api/v1/auth/refresh': { status: 401, body: { status: 401 } },
    });
    renderReset(<TopupsFlag />);

    expect(await screen.findByText('topups off, read')).toBeInTheDocument();
  });

  it("starts member B's help panel closed on Home, not on member A's half-filed request", async () => {
    stubApi({
      'GET /api/v1/support/settings': { status: 200, body: { assistantAvailable: true } },
      'GET /api/v1/support/kb/featured': { status: 200, body: [] },
    });
    setToken(jwt('a'), true);
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/workflows']}>
          <SupportWidget />
        </MemoryRouter>
      </QueryClientProvider>,
    );
    const user = userEvent.setup();
    await user.click(screen.getByRole('button', { name: 'Help' }));
    await user.click(
      within(screen.getByRole('dialog')).getByRole('button', { name: 'Send a support request' }),
    );
    expect(screen.getByText('New request')).toBeInTheDocument();

    act(() => setToken(null));
    act(() => setToken(jwt('b'), true));

    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    await user.click(screen.getByRole('button', { name: 'Help' }));
    const panel = screen.getByRole('dialog');
    expect(within(panel).getByRole('tab', { name: 'Home' })).toHaveAttribute(
      'aria-selected',
      'true',
    );
    expect(within(panel).queryByText('New request')).toBeNull();
  });

  it('keeps the help panel open when a refresh rotates the same account token', async () => {
    stubApi({
      'GET /api/v1/support/settings': { status: 200, body: { assistantAvailable: true } },
      'GET /api/v1/support/kb/featured': { status: 200, body: [] },
    });
    setToken(jwt('a', 1), true);
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/workflows']}>
          <SupportWidget />
        </MemoryRouter>
      </QueryClientProvider>,
    );
    await userEvent.setup().click(screen.getByRole('button', { name: 'Help' }));

    act(() => setToken(jwt('a', 2), true));

    expect(screen.getByRole('dialog')).toBeInTheDocument();
  });

  it("never shows member A's conversation to member B signing in on the same tab", async () => {
    let latest: { status: number; body: unknown } = {
      status: 404,
      body: { status: 404, code: 'conversation-not-found' },
    };
    const calls = stubApi({
      'GET /api/v1/features': {
        status: 200,
        body: { supportWidget: false, supportAssistant: true },
      },
      'GET /api/v1/support/settings': { status: 200, body: { assistantAvailable: true } },
      'GET /api/v1/support/kb/featured': { status: 200, body: [] },
      'GET /api/v1/support/assistant/conversations/latest': () => latest,
      'POST /api/v1/support/assistant/messages': {
        status: 200,
        body: {
          conversationId: 'c-a',
          message: {
            role: 'assistant',
            text: 'Trả lời riêng cho A',
            outcome: 'answered',
            sources: [],
          },
          quota: { remaining: 9, resetsAt: '2026-10-23T17:00:00Z' },
        },
      },
    });
    setToken(jwt('a'), true);
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    render(
      <QueryClientProvider client={queryClient}>
        <AccountCacheReset />
        <MemoryRouter initialEntries={['/workflows']}>
          <SupportWidget />
        </MemoryRouter>
      </QueryClientProvider>,
    );
    const user = userEvent.setup();
    await user.click(screen.getByRole('button', { name: 'Help' }));
    const panel = screen.getByRole('dialog', { name: 'Help Center' });
    await user.click(within(panel).getByRole('tab', { name: 'Assistant' }));
    const input = await within(panel).findByRole('textbox', { name: 'Your question' });
    await waitFor(() => expect(input).toBeEnabled());
    await user.type(input, 'Câu hỏi của A');
    await user.click(within(panel).getByRole('button', { name: 'Send' }));
    expect(await within(panel).findByText('Trả lời riêng cho A')).toBeInTheDocument();

    latest = { status: 404, body: { status: 404, code: 'conversation-not-found' } };
    const readsBefore = calls.filter((call) => call.path.endsWith('/conversations/latest')).length;
    act(() => setToken(null));
    act(() => setToken(jwt('b'), true));

    // The panel starts over for the new account: closed, so open it and go back to the Assistant.
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    await user.click(screen.getByRole('button', { name: 'Help' }));
    await user.click(
      within(screen.getByRole('dialog', { name: 'Help Center' })).getByRole('tab', {
        name: 'Assistant',
      }),
    );
    await waitFor(() =>
      expect(
        calls.filter((call) => call.path.endsWith('/conversations/latest')).length,
      ).toBeGreaterThan(readsBefore),
    );
    await screen.findByText(/Ask a question/);
    expect(screen.queryByText('Trả lời riêng cho A')).toBeNull();
    expect(screen.queryByText('Câu hỏi của A')).toBeNull();
  });
});
