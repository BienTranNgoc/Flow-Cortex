import { setToken } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { stubDialogElement } from '../../test/dialog';
import {
  ADMIN_ME,
  renderRoute,
  settled,
  staffMe,
  stubApi,
  type FakeReply,
  type RecordedCall,
} from '../../test/fakeApi';
import { CreditsPage } from './CreditsPage';
import { MemberCreditsPage } from './MemberCreditsPage';

const USER_ID = '481ea74a-eeb6-4ad6-99c1-3c117f57d230';
const ME = 'GET /api/v1/auth/me';
const USER = `GET /api/v1/users/${USER_ID}`;
const WALLET = `GET /api/v1/admin/users/${USER_ID}/credits`;
const LEDGER = `GET /api/v1/admin/users/${USER_ID}/credits/ledger`;
const ADJUST = `POST /api/v1/admin/users/${USER_ID}/credits/adjustments`;
const STEP_UP = 'POST /api/v1/me/step-up';

const VIEWER = staffMe('CUSTOMER_SUPPORT', ['user.account.view']);
const MEMBER = { id: USER_ID, name: 'Mai', email: 'm***@example.com', role: 'MEMBER' };
const ENTRY = {
  id: 'e1',
  type: 'ADJUSTMENT',
  amount: -20,
  runId: null,
  createdAt: '2026-12-02T03:00:00Z',
  reason: 'granted twice',
  actorEmail: 'boss@flowcortex.dev',
};

const ok = (body: unknown): FakeReply => ({ status: 200, body });

const ROUTES = {
  [ME]: ok(ADMIN_ME),
  [USER]: ok(MEMBER),
  [WALLET]: ok({ balance: 100, granted: 1000, adjustmentLimit: 500 }),
  [LEDGER]: ok({ items: [ENTRY], nextCursor: null }),
  [STEP_UP]: ok({ stepUpProof: 'proof-1', expiresAt: '2026-12-23T00:05:00Z' }),
};

function renderPage(routes: Parameters<typeof stubApi>[0] = {}) {
  const calls = stubApi({ ...ROUTES, ...routes });
  return { calls, ...renderRoute('/credits/:userId', `/credits/${USER_ID}`, <MemberCreditsPage />) };
}

const adjustments = (calls: RecordedCall[]) =>
  calls.filter((call) => call.path.endsWith('/adjustments')).map((call) => call.body);

async function fillAndReview(amount: string, reason: string, action = 'add') {
  await userEvent.selectOptions(await screen.findByLabelText('Action'), action);
  await userEvent.clear(screen.getByLabelText('Credits'));
  await userEvent.type(screen.getByLabelText('Credits'), amount);
  await userEvent.clear(screen.getByLabelText('Reason'));
  await userEvent.type(screen.getByLabelText('Reason'), reason);
  await userEvent.click(screen.getByRole('button', { name: 'Continue' }));
}

async function confirmWith(password: string) {
  const dialog = await screen.findByRole('dialog');
  await userEvent.type(within(dialog).getByLabelText('Your password'), password);
  await userEvent.click(within(dialog).getByRole('button', { name: 'Confirm' }));
  return dialog;
}

describe('MemberCreditsPage', () => {
  stubDialogElement();
  beforeEach(() => setToken('admin-token-credits', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('shows the balance and who made each adjustment and why, but no form without the permission', async () => {
    const { queryClient } = renderPage({ [ME]: ok(VIEWER) });

    const row = (await screen.findByText('granted twice')).closest('tr');
    expect(row).toHaveTextContent('Adjustment');
    expect(row).toHaveTextContent('-20');
    expect(row).toHaveTextContent('boss@flowcortex.dev');
    expect(screen.getByText('Balance').closest('article')).toHaveTextContent('100');
    await settled(queryClient);
    expect(screen.queryByRole('form', { name: 'Add or remove credit' })).not.toBeInTheDocument();
  });

  it('removes credit after the password check and reports the new balance', async () => {
    const { calls } = renderPage({
      [ADJUST]: ok({ id: 'e2', amount: -40, balance: 60, createdAt: '2026-12-23T00:00:00Z' }),
    });
    await fillAndReview('40', 'granted twice', 'remove');
    expect(await screen.findByRole('dialog')).toHaveTextContent(
      'Remove 40 credits from Mai. The balance becomes 60.',
    );
    await confirmWith('correct horse');

    expect(await screen.findByText('Done. The balance is now 60 credits.')).toBeInTheDocument();
    expect(calls.find((call) => call.path === '/api/v1/me/step-up')?.body).toEqual({
      password: 'correct horse',
      purpose: 'CREDIT_ADJUSTMENT',
    });
    expect(adjustments(calls)).toEqual([
      {
        amount: -40,
        reason: 'granted twice',
        idempotencyKey: expect.any(String),
        stepUpProof: 'proof-1',
      },
    ]);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByLabelText('Credits')).toHaveValue('');
  });

  it('keeps one request key while the same adjustment is retried, also after the dialog was closed', async () => {
    let failing = true;
    const { calls } = renderPage({
      [ADJUST]: () =>
        failing
          ? { status: 500 }
          : ok({ id: 'e2', amount: 40, balance: 140, createdAt: '2026-12-23T00:00:00Z' }),
    });
    await fillAndReview('40', 'goodwill');
    await confirmWith('pw');
    expect(await screen.findByRole('alert')).toHaveTextContent('The adjustment could not be made.');
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }));

    failing = false;
    await userEvent.click(screen.getByRole('button', { name: 'Continue' }));
    await confirmWith('pw');
    await waitFor(() => expect(adjustments(calls)).toHaveLength(2));

    const keys = adjustments(calls).map((body) => (body as { idempotencyKey: string }).idempotencyKey);
    expect(keys[0]).toBe(keys[1]);
  });

  it('sends nothing for a wrong password and shows the reason in the dialog', async () => {
    const { calls } = renderPage({
      [STEP_UP]: { status: 422, body: { status: 422, detail: 'The password is not correct.' } },
    });
    await fillAndReview('40', 'goodwill');
    const dialog = await confirmWith('nope');

    expect(await within(dialog).findByRole('alert')).toHaveTextContent('The password is not correct.');
    expect(adjustments(calls)).toHaveLength(0);
  });

  it('refuses an amount over the limit and a blank reason before asking for the password', async () => {
    renderPage();
    await fillAndReview('501', ' ');

    expect(await screen.findByText('Enter a whole number from 1 to 500.')).toBeInTheDocument();
    expect(screen.getByText('Enter a reason.')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('says so when credits are off and when the member does not exist', async () => {
    const { unmount } = renderPage({ [WALLET]: { status: 503 } });
    expect(await screen.findByText(/Credits are turned off/)).toBeInTheDocument();
    unmount();

    renderPage({ [WALLET]: { status: 404 } });
    expect(await screen.findByRole('alert')).toHaveTextContent('This member does not exist.');
  });
});

describe('CreditsPage', () => {
  beforeEach(() => setToken('admin-token-credits-list', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('searches members and links to the wallet of each', async () => {
    const calls = stubApi({
      [ME]: ok(VIEWER),
      'GET /api/v1/users': ok({ items: [MEMBER], page: 0, size: 20, total: 1 }),
    });
    renderRoute('/credits', '/credits', <CreditsPage />);

    expect(await screen.findByRole('link', { name: 'Open the wallet of Mai' })).toHaveAttribute(
      'href',
      `/credits/${USER_ID}`,
    );
    await userEvent.type(screen.getByLabelText('Find a member'), 'mai');
    await userEvent.click(screen.getByRole('button', { name: 'Search' }));

    await waitFor(() =>
      expect(
        calls.filter((call) => call.path === '/api/v1/users').at(-1)?.query.get('q'),
      ).toBe('mai'),
    );
  });
});
