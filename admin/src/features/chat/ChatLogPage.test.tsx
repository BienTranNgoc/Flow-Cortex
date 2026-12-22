import { setToken, type AdminChatLog } from '@flow-cortex/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { reachableItems } from '../../app/shell/nav';
import { renderRoute, staffMe, stubApi } from '../../test/fakeApi';
import { stubDialogElement } from '../../test/dialog';
import { ChatLogPage } from './ChatLogPage';

const LIST = 'GET /api/v1/admin/chat/conversations';
const READ = 'GET /api/v1/admin/chat/conversations/c-1/log';
const REASON = 'Ticket 1234, wrong answer';

const CONVERSATION = {
  id: 'c-1',
  memberId: 'm-1',
  memberEmail: 'lan@example.com',
  createdAt: '2026-12-22T06:00:00Z',
  lastActivityAt: '2026-12-22T07:00:00Z',
  messages: 3,
};
const FOUND = { items: [CONVERSATION], page: 0, size: 20, total: 1 };

const message = {
  role: 'user',
  kind: 'text',
  status: 'done',
  payload: null,
  createdAt: '2026-12-22T06:00:00Z',
  superseded: false,
  feedback: null,
};
const LOG: AdminChatLog = {
  conversation: CONVERSATION,
  title: 'Price question',
  messages: [
    { ...message, id: '1', body: 'first <b>try</b>', superseded: true },
    { ...message, id: '2', body: 'second try' },
    {
      ...message,
      id: '3',
      role: 'assistant',
      body: 'an answer',
      feedback: { verdict: 'down', reason: 'wrong price' },
    },
  ],
};

async function searchAndOpen(user: ReturnType<typeof userEvent.setup>) {
  renderRoute('/chat/conversations', '/chat/conversations', <ChatLogPage />);
  await user.type(
    screen.getByLabelText('Member email, member ID or conversation ID'),
    ' lan@example.com {Enter}',
  );
  await user.click(await screen.findByRole('button', { name: 'Read conversation c-1' }));
}

beforeEach(() => setToken('admin-token-chat-log', true));
afterEach(() => {
  setToken(null);
  vi.unstubAllGlobals();
});

describe('ChatLogPage', () => {
  stubDialogElement();

  it('reads nothing before a long enough reason, then labels replaced and rated messages', async () => {
    const calls = stubApi({
      [LIST]: { status: 200, body: FOUND },
      [READ]: { status: 200, body: LOG },
    });
    const user = userEvent.setup();
    await searchAndOpen(user);

    expect(calls[0]?.query.get('q')).toBe('lan@example.com');
    const dialog = screen.getByRole('dialog');
    await user.type(within(dialog).getByRole('textbox'), 'short');
    await user.click(within(dialog).getByRole('button', { name: 'Record and read' }));
    expect(within(dialog).getByRole('alert')).toHaveTextContent('at least 10 characters');
    expect(calls).toHaveLength(1);

    await user.clear(within(dialog).getByRole('textbox'));
    await user.type(within(dialog).getByRole('textbox'), REASON);
    await user.click(within(dialog).getByRole('button', { name: 'Record and read' }));

    expect(await screen.findByRole('heading', { name: 'Price question' })).toHaveFocus();
    expect(calls.at(-1)?.query.get('reason')).toBe(REASON);
    const [replaced, live, answer] = within(
      screen.getByRole('list', { name: 'Messages' }),
    ).getAllByRole('listitem');
    expect(replaced).toHaveTextContent('Replaced by an edit');
    expect(replaced).toHaveTextContent('first <b>try</b>');
    expect(live).not.toHaveTextContent('Replaced by an edit');
    expect(answer).toHaveTextContent('Rated bad');
    expect(answer).toHaveTextContent('Rating reason: wrong price');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Back to the results' }));
    expect(screen.queryByText('second try')).not.toBeInTheDocument();
    expect(screen.getByText('lan@example.com')).toBeInTheDocument();
  });

  it('opens nothing and says why when the read cannot be recorded', async () => {
    stubApi({
      [LIST]: { status: 200, body: FOUND },
      [READ]: { status: 503, body: { status: 503, detail: 'audit' } },
    });
    const user = userEvent.setup();
    await searchAndOpen(user);

    await user.type(screen.getByRole('textbox', { name: /Reason/ }), REASON);
    await user.click(screen.getByRole('button', { name: 'Record and read' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('nothing was opened');
    expect(screen.getByRole('dialog')).toBeInTheDocument();
  });

  it('explains a switched-off server and an unmatched search', async () => {
    let reply: { status: number; body: unknown } = {
      status: 503,
      body: { status: 503, code: 'chat-log-disabled' },
    };
    stubApi({ [LIST]: () => reply });
    const user = userEvent.setup();
    renderRoute('/chat/conversations', '/chat/conversations', <ChatLogPage />);
    const box = screen.getByLabelText('Member email, member ID or conversation ID');
    await user.type(box, 'lan@example.com{Enter}');
    expect(await screen.findByText(/switched off on this server/)).toBeInTheDocument();

    reply = { status: 200, body: { ...FOUND, items: [], total: 0 } };
    await user.type(box, '.vn{Enter}');
    expect(await screen.findByText(/No conversation matches/)).toBeInTheDocument();
  });

  it('is reachable only with its own key', () => {
    const paths = (me: ReturnType<typeof staffMe>) => reachableItems(me).map((item) => item.path);
    expect(paths(staffMe('SUPPORT_LEAD', ['chat.conversation.view']))).toEqual([
      '/chat/conversations',
    ]);
    expect(
      paths(staffMe('OPERATION_MANAGER', ['user.account.view', 'platform.setting.view'])),
    ).not.toContain('/chat/conversations');
  });
});
