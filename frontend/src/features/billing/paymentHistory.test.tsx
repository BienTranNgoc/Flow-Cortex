import { setToken } from '@flow-cortex/api-client';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { AcceptedTermsPage } from './AcceptedTermsPage';
import { PaymentHistoryPage } from './PaymentHistoryPage';
import { TransactionDetailPage } from './TransactionDetailPage';

const ID = '3f2b8c1e-5a4d-4e7b-9c10-0a1b2c3d4e5f';
const REF = 'fc_0123456789abcdef0123456789abcdef';
const DETAIL = `GET /api/v1/billing/transactions/${ID}`;
const TERMS = `GET /api/v1/billing/agreements/${ID}`;
const AT = '2026-12-23T03:00:00Z';
const ok = (body: unknown) => ({ status: 200, body });

const payment = (status: string, more: object = {}) => ({
  id: ID,
  kind: 'topup',
  description: 'Nạp 10.000 credit (Starter)',
  amountVnd: 50000,
  status,
  openedAt: AT,
  succeededAt: null,
  orderRef: REF,
  provider: 'test',
  instrument: null,
  providerPayType: null,
  providerTransactionId: null,
  outcomeCode: null,
  credits: 10000,
  creditStatus: null,
  timeline: [{ at: AT, kind: 'opened', code: null }],
  simulated: false,
  expiresAt: null,
  late: false,
  ...more,
});

const agreement = (source: string, sections: unknown) => ({
  purchase: { transactionId: ID, acceptedAt: AT, status: 'succeeded' },
  terms: { source, slug: 'legal-payment', revisionId: null, publishedAt: AT },
  sections,
  seoMeta: {},
});
const DOCUMENT = [
  {
    type: 'legalDoc',
    schemaVersion: 1,
    data: {
      title: { vi: 'Điều khoản thanh toán', en: 'Payment terms' },
      body: { vi: 'Nội dung', en: 'You can ask for a refund.' },
      docVersion: '1.2',
      effectiveDate: '2026-12-01',
    },
  },
];

const renderDetail = () =>
  renderRoute(
    '/billing/transactions/:transactionId',
    `/billing/transactions/${ID}`,
    <TransactionDetailPage />,
    <Route path="/billing/transactions/:transactionId/terms" element={<AcceptedTermsPage />} />,
  );
const renderTerms = () =>
  renderRoute(
    '/billing/transactions/:transactionId/terms',
    `/billing/transactions/${ID}/terms`,
    <AcceptedTermsPage />,
  );

describe('payment history', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('lists the payments checkout made and links to each', async () => {
    stubApi({
      'GET /api/v1/billing/transactions': ok({
        data: [payment('succeeded')],
        meta: { total: 1, page: 0, size: 20 },
      }),
    });
    renderRoute('/billing/transactions', '/billing/transactions', <PaymentHistoryPage />);

    const link = await screen.findByRole('link', { name: 'Nạp 10.000 credit (Starter)' });
    expect(link).toHaveAttribute('href', `/billing/transactions/${ID}`);
    expect(link.closest('tr')).toHaveTextContent('50,000 ₫');
    expect(link.closest('tr')).toHaveTextContent('Paid');
  });

  it.each([
    ['succeeded', 'added', 'Added to your wallet'],
    ['succeeded', 'waiting', 'Being added to your wallet'],
    ['succeeded', 'held', 'Not added, waiting for a check'],
    ['refunded', 'taken_back', 'Taken back'],
  ])('says where the credit of a %s payment is: %s', async (status, creditStatus, text) => {
    stubApi({ [DETAIL]: ok(payment(status, { creditStatus })) });
    renderDetail();

    const credits = (await screen.findByText('Credits')).closest('div');
    expect(credits).toHaveTextContent('10,000 credits');
    expect(credits).toHaveTextContent(text);
    expect(screen.getByRole('note')).toHaveTextContent('Test payment, no real money.');
    expect(screen.queryByRole('link', { name: 'Open the order' })).not.toBeInTheDocument();
  });

  it('leads a waiting payment back to its order and shows a refund in the timeline', async () => {
    let reply = payment('pending');
    stubApi({ [DETAIL]: () => ok(reply) });
    const { unmount } = renderDetail();
    expect(await screen.findByRole('link', { name: 'Open the order' })).toHaveAttribute(
      'href',
      `/billing/return?orderId=${REF}`,
    );
    unmount();

    reply = payment('refunded', {
      timeline: [
        { at: AT, kind: 'paid', code: null },
        { at: '2026-12-23T04:00:00Z', kind: 'refunded', code: null },
      ],
    });
    renderDetail();
    const timeline = await screen.findByRole('region', { name: 'Timeline' });
    expect(within(timeline).getAllByRole('listitem')[0]).toHaveTextContent('Refunded');
  });

  it('shows no credit line for a payment that buys none', async () => {
    stubApi({ [DETAIL]: ok(payment('succeeded', { kind: 'plan_purchase', credits: null })) });
    renderDetail();

    expect(await screen.findByText('Plan purchase')).toBeInTheDocument();
    expect(screen.queryByText('Credits')).not.toBeInTheDocument();
  });

  it('opens the terms accepted with the payment and says they were recorded', async () => {
    stubApi({
      [DETAIL]: ok(payment('succeeded')),
      [TERMS]: ok(agreement('recorded', DOCUMENT)),
    });
    renderDetail();
    await userEvent.click(await screen.findByRole('link', { name: 'View the terms you accepted' }));

    expect(await screen.findByRole('heading', { name: 'Payment terms' })).toBeInTheDocument();
    expect(screen.getByText('You can ask for a refund.')).toBeInTheDocument();
    expect(screen.getByRole('note')).toHaveTextContent('This is the version recorded when');
    expect(screen.getByRole('link', { name: 'Back to the payment' })).toHaveAttribute(
      'href',
      `/billing/transactions/${ID}`,
    );
  });

  it.each([
    ['reconstructed', 'This is the version that was in force when'],
    ['no_record', 'No version was recorded for this payment.'],
  ])('does not claim that %s terms were recorded', async (source, text) => {
    stubApi({ [TERMS]: ok(agreement(source, DOCUMENT)) });
    renderTerms();

    expect(await screen.findByRole('note')).toHaveTextContent(text);
  });

  it.each([
    ['another member’s payment', { status: 404, body: {} }, 'We could not find this payment.'],
    ['no terms', { status: 503, body: {} }, 'There are no terms to show for this payment right now.'],
    ['an unreadable document', ok(agreement('recorded', [])), 'There are no terms to show for this payment right now.'],
    ['a failure', { status: 500, body: {} }, 'We could not load the terms.'],
  ])('explains %s', async (_name, reply, text) => {
    stubApi({ [TERMS]: reply });
    renderTerms();

    expect(await screen.findByText(text)).toBeInTheDocument();
  });
});
