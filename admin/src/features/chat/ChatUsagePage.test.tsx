import { setToken, type AdminChatUsage, type ChatUsageTally } from '@flow-cortex/api-client';
import { fireEvent, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { NAV, reachableItems } from '../../app/shell/nav';
import { renderRoute, staffMe, stubApi } from '../../test/fakeApi';
import { ChatUsagePage } from './ChatUsagePage';

const USAGE = 'GET /api/v1/admin/chat/usage';
const MEMBERS = 'GET /api/v1/admin/chat/usage/members';

function tally(overrides: Partial<ChatUsageTally> = {}): ChatUsageTally {
  return {
    turns: 4,
    partialTurns: 0,
    unknownTurns: 0,
    unpricedTurns: 0,
    inputTokens: 1000,
    outputTokens: 200,
    costCredits: 3.6,
    ...overrides,
  };
}

const NOTHING_KNOWN = tally({
  turns: 2,
  unknownTurns: 2,
  inputTokens: null,
  outputTokens: null,
  costCredits: null,
});

const REPORT: AdminChatUsage = {
  from: '2026-11-24',
  to: '2026-12-23',
  total: tally({ turns: 9, partialTurns: 1, unknownTurns: 2, unpricedTurns: 3 }),
  days: [{ day: '2026-12-23', usage: tally({ partialTurns: 1 }) }],
  models: [
    { modelKey: 'gemini-3.8-flash', usage: tally() },
    {
      modelKey: 'gemini-3.5-flash',
      usage: tally({
        turns: 3,
        unpricedTurns: 3,
        inputTokens: 36,
        outputTokens: 21,
        costCredits: null,
      }),
    },
    { modelKey: null, usage: NOTHING_KNOWN },
  ],
};

const MEMBER_PAGE = {
  items: [
    { memberId: 'm-1', email: 'lan@example.com', usage: tally() },
    { memberId: 'm-2', email: null, usage: NOTHING_KNOWN },
  ],
  page: 0,
  size: 20,
  total: 25,
};

function renderPage() {
  return renderRoute('/chat/usage', '/chat/usage', <ChatUsagePage />);
}

/** The table's scroll region: its section carries the same heading. */
function tableRegion(name: string): HTMLElement {
  const table = screen
    .getAllByRole('table')
    .find((candidate) => candidate.parentElement?.getAttribute('aria-label') === name);
  if (!table) throw new Error(`no table ${name}`);
  return table;
}

function row(name: string, first: string): (string | null)[] {
  const found = within(tableRegion(name))
    .getAllByRole('row')
    .find((candidate) => candidate.textContent?.startsWith(first));
  if (!found) throw new Error(`no row ${first}`);
  return within(found)
    .getAllByRole('cell')
    .map((cell) => cell.textContent);
}

beforeEach(() => setToken('admin-token-chat-usage', true));
afterEach(() => {
  setToken(null);
  vi.unstubAllGlobals();
});

describe('ChatUsagePage', () => {
  it('shows missing counts and prices apart and never as zero', async () => {
    stubApi({
      [USAGE]: { status: 200, body: REPORT },
      [MEMBERS]: { status: 200, body: MEMBER_PAGE },
    });
    renderPage();

    await screen.findByText('lan@example.com');
    const summary = screen.getByRole('region', { name: 'Totals for the range' });
    expect(within(summary).getByText('at least 3.6')).toBeInTheDocument();
    expect(within(summary).getByText('2 / 3')).toBeInTheDocument();
    expect(row('By day', '2026-12-23')).toEqual([
      '2026-12-23',
      '4',
      '1',
      '0',
      '0',
      'at least 1,000',
      'at least 200',
      'at least 3.6',
    ]);
    expect(row('By model', 'gemini-3.8')).toEqual([
      'gemini-3.8-flash',
      '4',
      '0',
      '0',
      '0',
      '1,000',
      '200',
      '3.6',
    ]);
    expect(row('By model', 'gemini-3.5')).toEqual([
      'gemini-3.5-flash',
      '3',
      '0',
      '0',
      '3',
      '36',
      '21',
      'No data',
    ]);
    expect(row('By model', 'Model not')).toEqual([
      'Model not recorded',
      '2',
      '0',
      '2',
      '0',
      'No data',
      'No data',
      'No data',
    ]);
    expect(row('By member', 'Deleted')[0]).toBe('Deleted account m-2');
  });

  it('asks for the chosen range, returns to the first member page and refuses a reversed one', async () => {
    const calls = stubApi({
      [USAGE]: { status: 200, body: REPORT },
      [MEMBERS]: { status: 200, body: MEMBER_PAGE },
    });
    const user = userEvent.setup();
    renderPage();

    await screen.findByText('lan@example.com');
    expect(screen.getByLabelText('From day')).toHaveValue('2026-11-24');
    await user.click(screen.getByRole('button', { name: /next/i }));
    await vi.waitFor(() => expect(calls.at(-1)?.query.get('page')).toBe('1'));

    fireEvent.change(screen.getByLabelText('From day'), { target: { value: '2026-12-01' } });
    await vi.waitFor(() => {
      const members = calls.filter((call) => call.path.endsWith('/members')).at(-1);
      expect(members?.query.get('from')).toBe('2026-12-01');
      expect(members?.query.get('page')).toBe('0');
    });
    const sent = calls.length;
    fireEvent.change(screen.getByLabelText('To day'), { target: { value: '2026-11-30' } });

    expect(screen.getByRole('alert')).toHaveTextContent('must not be after the end day');
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
    expect(calls).toHaveLength(sent);
  });

  it('says when a range has no turns and repeats the reason the server refuses one', async () => {
    let reply: { status: number; body: unknown } = {
      status: 200,
      body: {
        ...REPORT,
        total: { ...NOTHING_KNOWN, turns: 0, unknownTurns: 0 },
        days: [],
        models: [],
      },
    };
    stubApi({ [USAGE]: () => reply });
    renderPage();
    expect(await screen.findByText('No chat turns in this range.')).toBeInTheDocument();

    reply = {
      status: 400,
      body: { status: 400, errors: { from: 'A range covers at most 366 days' } },
    };
    fireEvent.change(screen.getByLabelText('From day'), { target: { value: '2020-01-01' } });

    expect(await screen.findByRole('alert')).toHaveTextContent('A range covers at most 366 days');
    expect(screen.getByRole('button', { name: 'Retry' })).toBeInTheDocument();
  });

  it('is reachable with the model view key only', () => {
    const chat = NAV.find((group) => group.id === 'chat');
    expect(chat?.items.map((item) => item.path)).toContain('/chat/usage');
    const paths = (me: ReturnType<typeof staffMe>) => reachableItems(me).map((item) => item.path);
    expect(paths(staffMe('PLATFORM_OPERATOR', ['ai.model.view']))).toContain('/chat/usage');
    expect(paths(staffMe('CUSTOMER_SUPPORT', ['support.ticket.view']))).not.toContain(
      '/chat/usage',
    );
  });
});
