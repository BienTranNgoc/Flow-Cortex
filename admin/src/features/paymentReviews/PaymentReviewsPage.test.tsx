import { setToken } from '@flow-cortex/api-client';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { reachableItems } from '../../app/shell/nav';
import { ADMIN_ME, renderRoute, staffMe, stubApi, type FakeReply } from '../../test/fakeApi';
import { PaymentReviewsPage } from './PaymentReviewsPage';

const REVIEWS = 'GET /api/v1/admin/payment-reviews';
const REVIEW = {
  id: 'r1',
  reason: 'paid_after_close',
  transactionId: 't1',
  userId: 'u1',
  orderRef: 'fc_0123456789abcdef0123456789abcdef',
  description: 'Top-up',
  amountVnd: 50000,
  status: 'succeeded',
  credits: 10000,
  resultCode: 'paid',
  statedAmountVnd: 20000,
  evidenceRef: 'ev',
  createdAt: '2026-12-23T03:00:00Z',
};
const page = (items: unknown[]): FakeReply => ({
  status: 200,
  body: { items, page: 0, size: 25, total: items.length },
});

function renderPage(reply: FakeReply | (() => FakeReply)) {
  stubApi({ 'GET /api/v1/auth/me': { status: 200, body: ADMIN_ME }, [REVIEWS]: reply });
  renderRoute('/payment-reviews', '/payment-reviews', <PaymentReviewsPage />);
}

describe('PaymentReviewsPage', () => {
  beforeEach(() => setToken('admin-token-reviews', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('lists why a payment waits, both amounts, and the way to the wallet', async () => {
    renderPage(page([REVIEW]));

    const row = (await screen.findByText('Paid after the order closed')).closest('tr');
    expect(row).toHaveTextContent('50,000 ₫');
    expect(row).toHaveTextContent('Provider stated 20,000 ₫');
    expect(row).toHaveTextContent(REVIEW.orderRef);
    expect(
      await screen.findByRole('link', { name: `Open the wallet of the payer of ${REVIEW.orderRef}` }),
    ).toHaveAttribute('href', '/credits/u1');
  });

  it('says when a paid plan could not be applied', async () => {
    renderPage(page([{ ...REVIEW, reason: 'plan_not_applicable' }]));

    expect(await screen.findByText('The plan could not be applied')).toBeInTheDocument();
  });

  it('retries a failed read and says when nothing waits', async () => {
    let reply: FakeReply = { status: 500, body: {} };
    renderPage(() => reply);
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not load the payments.');

    reply = page([]);
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('No payment waits for you')).toBeInTheDocument();
  });

  it('is reachable only with its own key', () => {
    const paths = (keys: Parameters<typeof staffMe>[1]) =>
      reachableItems(staffMe('OPERATION_MANAGER', keys)).map((item) => item.path);
    expect(paths(['payment.review.view'])).toContain('/payment-reviews');
    expect(paths(['payment.setting.view'])).not.toContain('/payment-reviews');
  });
});
