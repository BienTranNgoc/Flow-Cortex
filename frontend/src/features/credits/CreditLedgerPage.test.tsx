import { setToken } from '@flow-cortex/api-client';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, settled, stubApi } from '../../test/fakeApi';
import { CreditLedgerPage } from './CreditLedgerPage';

const LEDGER = 'GET /api/v1/credits/ledger';
const ON = {
  'GET /api/v1/features': { status: 200, body: { credits: true } },
  'GET /api/v1/credits/balance': { status: 200, body: { balance: 970, granted: 1000 } },
};

const CHARGE = {
  id: 'e2',
  type: 'CHARGE',
  amount: -30,
  runId: 'run-1',
  createdAt: '2026-12-02T03:00:00Z',
};
const GIFT = {
  id: 'e1',
  type: 'GIFT',
  amount: 1000,
  runId: null,
  createdAt: '2026-12-01T03:00:00Z',
};

const page = (items: unknown[], nextCursor: string | null = null) => ({
  status: 200,
  body: { items, nextCursor },
});

/** The query of every ledger request so far; the recorded calls keep only the path. */
const ledgerQueries = () =>
  vi
    .mocked(fetch)
    .mock.calls.map(([input]) => new URL(input as string, 'http://localhost'))
    .filter((url) => url.pathname === '/api/v1/credits/ledger')
    .map((url) => url.searchParams);

const renderPage = () => renderRoute('/billing/credits', '/billing/credits', <CreditLedgerPage />);

describe('CreditLedgerPage', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('lists each entry with its type, signed amount and a link to the run it belongs to', async () => {
    stubApi({ ...ON, [LEDGER]: page([CHARGE, GIFT]) });
    renderPage();

    const rows = within(await screen.findByRole('table', { name: 'Credit entries' }))
      .getAllByRole('row')
      .slice(1);
    expect(rows[0]).toHaveTextContent('Charge');
    expect(rows[0]).toHaveTextContent('-30');
    expect(within(rows[0] as HTMLElement).getByRole('link')).toHaveAttribute('href', '/runs/run-1');
    expect(rows[1]).toHaveTextContent('Gift');
    expect(rows[1]).toHaveTextContent('+1,000');
    expect(within(rows[1] as HTMLElement).queryByRole('link')).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Credit ledger' })).toHaveAttribute(
      'aria-current',
      'page',
    );
  });

  it('follows the cursor for more entries', async () => {
    let answered = 0;
    stubApi({
      ...ON,
      [LEDGER]: () => (answered++ === 0 ? page([CHARGE], 'c1') : page([GIFT])),
    });
    renderPage();

    await userEvent.click(await screen.findByRole('button', { name: 'Load more' }));

    await waitFor(() => expect(screen.getAllByRole('row')).toHaveLength(3));
    expect(screen.queryByRole('button', { name: 'Load more' })).not.toBeInTheDocument();
    expect(ledgerQueries().map((query) => query.get('cursor'))).toEqual([null, 'c1']);
  });

  it('sends the chosen type and days, and says when nothing matches', async () => {
    stubApi({ ...ON, [LEDGER]: page([]) });
    const { queryClient } = renderPage();
    expect(await screen.findByText('No credit has been added or used yet.')).toBeInTheDocument();

    await userEvent.selectOptions(screen.getByLabelText('Type'), 'ADJUSTMENT');
    fireEvent.change(screen.getByLabelText('From'), { target: { value: '2026-12-01' } });
    expect(await screen.findByText('No entry matches these filters.')).toBeInTheDocument();
    await settled(queryClient);

    const query = ledgerQueries().at(-1);
    expect(query?.get('type')).toBe('ADJUSTMENT');
    expect(query?.get('from')).toBe('2026-11-30T17:00:00.000Z');

    fireEvent.change(screen.getByLabelText('To'), { target: { value: '2026-11-01' } });
    expect(screen.getByRole('alert')).toHaveTextContent('The first day must not be after the last');

    await userEvent.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(screen.getByLabelText('Type')).toHaveValue('');
  });

  it('offers a retry when the entries cannot be read', async () => {
    let failing = true;
    stubApi({ ...ON, [LEDGER]: () => (failing ? { status: 500 } : page([GIFT])) });
    renderPage();

    expect(await screen.findByRole('alert')).toHaveTextContent('Could not load your credit ledger.');
    failing = false;
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));

    expect(await screen.findByRole('table')).toBeInTheDocument();
  });

  it('reads nothing and says so while credits are off', async () => {
    const calls = stubApi({ 'GET /api/v1/features': { status: 200, body: { credits: false } } });
    renderPage();

    expect(await screen.findByText('Credits are turned off.')).toBeInTheDocument();
    expect(calls.some((call) => call.path.startsWith('/api/v1/credits'))).toBe(false);
    expect(screen.queryByRole('link', { name: 'Credit ledger' })).not.toBeInTheDocument();
  });
});
