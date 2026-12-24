import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, settled, stubApi } from '../../../test/fakeApi';
import type { CardModel } from './cardModel';
import { ConfirmCard } from './ConfirmCard';

const CONFIRM = 'POST /api/v1/chat/conversations/c1/cards/m1/confirm';

const IMAGE_CARD: CardModel = {
  kind: 'run',
  state: 'pending',
  workflowName: 'Photo polish',
  estimatedCredits: 12,
  estimate: null,
  expiresAt: null,
  uploads: [{ uploadId: 'u1', fileName: 'cup.png' }],
  input: '',
  product: { productName: '', description: '', cta: '', price: '', promotion: '' },
  runId: null,
};

const VIDEO_CARD: CardModel = {
  ...IMAGE_CARD,
  kind: 'ad_video',
  workflowName: 'Ad Video',
  product: { productName: 'Phin coffee', description: '', cta: '', price: '45k', promotion: 'Buy 2 get 1' },
};

const PRICED_CARD: CardModel = {
  ...IMAGE_CARD,
  estimate: {
    totalCredits: 12,
    steps: [
      { order: 1, type: 'generate_storyboard', credits: 4 },
      { order: 2, type: 'render_video', credits: 8 },
    ],
  },
  expiresAt: new Date(Date.now() + 30 * 60_000).toISOString(),
};

const LAPSED_CARD: CardModel = { ...PRICED_CARD, expiresAt: new Date(Date.now() - 60_000).toISOString() };

function renderCard(card: CardModel) {
  return renderRoute('/chat/:id', '/chat/c1', <ConfirmCard conversationId="c1" messageId="m1" card={card} />);
}

describe('ConfirmCard', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('shows the answers of an input form by their labels', () => {
    stubApi({});
    renderCard({ ...IMAGE_CARD, uploads: [], answers: [{ label: 'Topic', value: 'Tea' }] });

    expect(screen.getByText('Topic')).toBeInTheDocument();
    expect(screen.getByText('Tea')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Run' })).toBeEnabled();
  });

  it('lists the image, the workflow and the estimated cost, and starts one run for a double click', async () => {
    const calls = stubApi({
      [CONFIRM]: { status: 200, body: { runId: 'r1' } },
      'GET /api/v1/chat/conversations/c1/messages': { status: 200, body: [] },
    });
    const { queryClient } = renderCard(IMAGE_CARD);
    await settled(queryClient);

    expect(screen.getByText('Photo polish')).toBeInTheDocument();
    expect(screen.getByText('cup.png')).toBeInTheDocument();
    expect(screen.getByText('Estimated cost: 12 credits')).toBeInTheDocument();

    const run = screen.getByRole('button', { name: 'Run' });
    await userEvent.dblClick(run);

    expect(await screen.findByText('Run started')).toBeInTheDocument();
    expect(calls.filter((call) => call.path.endsWith('/confirm'))).toHaveLength(1);
    expect(calls.find((call) => call.path.endsWith('/confirm'))?.body).toEqual({ acknowledgeCost: false });
  });

  it('shows the shortfall and starts nothing until Run anyway is chosen', async () => {
    let answers = 0;
    const calls = stubApi({
      [CONFIRM]: () =>
        answers++ === 0
          ? {
              status: 402,
              body: { status: 402, code: 'INSUFFICIENT_CREDITS', balance: 5, required: 12, shortfall: 7 },
            }
          : { status: 200, body: { runId: 'r1' } },
      'GET /api/v1/chat/conversations/c1/messages': { status: 200, body: [] },
    });
    const { queryClient } = renderCard(IMAGE_CARD);
    await settled(queryClient);

    await userEvent.click(screen.getByRole('button', { name: 'Run' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('you have 5, this run needs 12 (short 7)');
    expect(calls.filter((call) => call.path.endsWith('/confirm'))).toHaveLength(1);

    await userEvent.click(screen.getByRole('button', { name: 'Run anyway' }));

    expect(await screen.findByText('Run started')).toBeInTheDocument();
    const confirms = calls.filter((call) => call.path.endsWith('/confirm'));
    expect(confirms.map((call) => call.body)).toEqual([{ acknowledgeCost: false }, { acknowledgeCost: true }]);
  });

  it('keeps Run off until the Ad Video description has text, then sends the edited fields', async () => {
    const calls = stubApi({
      [CONFIRM]: { status: 200, body: { runId: 'r1' } },
      'GET /api/v1/chat/conversations/c1/messages': { status: 200, body: [] },
    });
    const { queryClient } = renderCard(VIDEO_CARD);
    await settled(queryClient);

    expect(screen.getByLabelText('Product name')).toHaveValue('Phin coffee');
    expect(screen.getByLabelText(/Price/)).toHaveValue('45k');
    const run = screen.getByRole('button', { name: 'Run' });
    expect(run).toBeDisabled();

    await userEvent.type(screen.getByLabelText('Description'), 'Slow-drip Vietnamese coffee');
    expect(run).toBeEnabled();
    await userEvent.click(run);

    await waitFor(() => expect(calls.some((call) => call.path.endsWith('/confirm'))).toBe(true));
    expect(calls.find((call) => call.path.endsWith('/confirm'))?.body).toEqual({
      acknowledgeCost: false,
      adVideo: {
        productName: 'Phin coffee',
        description: 'Slow-drip Vietnamese coffee',
        price: '45k',
        promotion: 'Buy 2 get 1',
      },
    });
  });

  it.each([
    [0, false],
    [1, true],
    [2, true],
    [3, true],
    [4, false],
  ])('an Ad Video card with %i images has Run enabled: %s', async (count, enabled) => {
    stubApi({});
    const uploads = Array.from({ length: count }, (_, i) => ({ uploadId: `u${i}`, fileName: `cup-${i}.png` }));
    const product = { ...VIDEO_CARD.product, description: 'Slow-drip Vietnamese coffee' };
    const { queryClient } = renderCard({ ...VIDEO_CARD, uploads, product });
    await settled(queryClient);

    const run = screen.getByRole('button', { name: 'Run' });
    if (enabled) expect(run).toBeEnabled();
    else expect(run).toBeDisabled();
  });

  it('shows the total and what each step costs for a priced card', async () => {
    stubApi({});
    const { queryClient } = renderCard(PRICED_CARD);
    await settled(queryClient);

    expect(screen.getByText('Estimated cost: 12 credits')).toBeInTheDocument();
    const steps = screen.getByRole('list', { name: 'Cost per step' });
    expect(steps).toHaveTextContent('Final render');
    expect(within(steps).getAllByRole('listitem')).toHaveLength(2);
    expect(within(steps).getByText('8')).toHaveClass('chat-card__credits');
    expect(screen.getByRole('button', { name: 'Run' })).toBeEnabled();
  });

  it('shows no price for a card proposed while credits are off', async () => {
    stubApi({});
    const { queryClient } = renderCard({ ...IMAGE_CARD, estimatedCredits: null });
    await settled(queryClient);

    expect(screen.queryByText(/Estimated cost/)).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Run' })).toBeEnabled();
  });

  it('shows when a pending card stops being valid, and hides it once the card is past its expiry', async () => {
    const pending = renderCard(PRICED_CARD);
    await settled(pending.queryClient);

    expect(screen.getByText(/^Valid until \d{1,2}:\d{2}/)).toBeInTheDocument();
    pending.unmount();

    const lapsed = renderCard(LAPSED_CARD);
    await settled(lapsed.queryClient);

    expect(screen.queryByText(/Valid until/)).not.toBeInTheDocument();
  });

  it('replaces Run with an expired notice and Ask again for a card past its expiry', async () => {
    const calls = stubApi({
      'POST /api/v1/chat/conversations/c1/messages': { status: 202, body: {} },
      'GET /api/v1/chat/conversations/c1/messages': { status: 200, body: [] },
    });
    const { queryClient } = renderCard(LAPSED_CARD);
    await settled(queryClient);

    expect(screen.getByRole('alert')).toHaveTextContent('This card expired. Ask again to get a fresh one.');
    expect(screen.queryByRole('button', { name: 'Run' })).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Ask again' }));

    await waitFor(() => expect(calls.some((call) => call.method === 'POST')).toBe(true));
    const sent = calls.find((call) => call.method === 'POST');
    expect(sent?.path).toBe('/api/v1/chat/conversations/c1/messages');
    expect(sent?.body).toEqual({
      text: 'Please prepare “Photo polish” again.',
      attachments: [{ uploadId: 'u1', fileName: 'cup.png' }],
    });
    expect(calls.filter((call) => call.path.endsWith('/confirm'))).toHaveLength(0);
  });

  it('turns into the expired state when the server refuses the confirm as expired', async () => {
    stubApi({
      [CONFIRM]: { status: 409, body: { status: 409, code: 'chat-card-expired', detail: 'expired' } },
    });
    const { queryClient } = renderCard(PRICED_CARD);
    await settled(queryClient);

    await userEvent.click(screen.getByRole('button', { name: 'Run' }));

    expect(await screen.findByRole('button', { name: 'Ask again' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Run' })).not.toBeInTheDocument();
  });

  it('shows the new price when the estimate changed and runs only on a fresh Run', async () => {
    let answers = 0;
    const calls = stubApi({
      [CONFIRM]: () =>
        answers++ === 0
          ? {
              status: 409,
              body: {
                status: 409,
                code: 'chat-card-estimate-changed',
                estimate: { totalCredits: 15, steps: [{ order: 1, type: 'render_video', credits: 15 }] },
              },
            }
          : { status: 200, body: { runId: 'r1' } },
      'GET /api/v1/chat/conversations/c1/messages': { status: 200, body: [] },
    });
    const { queryClient } = renderCard(PRICED_CARD);
    await settled(queryClient);

    await userEvent.click(screen.getByRole('button', { name: 'Run' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('The price changed to 15 credits. Review it, then run again.');
    expect(screen.getByText('Estimated cost: 15 credits')).toBeInTheDocument();
    expect(screen.queryByText('Run started')).not.toBeInTheDocument();
    expect(calls.filter((call) => call.path.endsWith('/confirm'))).toHaveLength(1);

    await userEvent.click(screen.getByRole('button', { name: 'Run' }));

    expect(await screen.findByText('Run started')).toBeInTheDocument();
    expect(calls.filter((call) => call.path.endsWith('/confirm'))).toHaveLength(2);
  });

  it('shows why an image was refused, not that it expired, and leaves Run on', async () => {
    const reason = "This file isn't a valid image file. Accepted: .jpg, .jpeg, .png, .webp.";
    stubApi({
      [CONFIRM]: {
        status: 400,
        body: { status: 400, code: 'chat-card-invalid', detail: 'Check the card.', errors: { attachments: reason } },
      },
    });
    const { queryClient } = renderCard(IMAGE_CARD);
    await settled(queryClient);

    await userEvent.click(screen.getByRole('button', { name: 'Run' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(reason);
    expect(screen.queryByText(/Image expired/)).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Run' })).toBeEnabled();
  });

  it('asks for new images when the stored ones expired and keeps Run off until one is ready', async () => {
    stubApi({});
    const { queryClient } = renderCard({ ...IMAGE_CARD, state: 'images-expired' });
    await settled(queryClient);

    expect(screen.getByRole('alert')).toHaveTextContent('Image expired — attach again');
    expect(screen.getByRole('button', { name: 'Run' })).toBeDisabled();
    expect(screen.getByLabelText('Attach images again')).toBeInTheDocument();
  });
});
