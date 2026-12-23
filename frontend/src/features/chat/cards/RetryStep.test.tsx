import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, settled, stubApi, type Handler } from '../../../test/fakeApi';
import { RunCard } from './RunCard';

const RUN = '/api/v1/runs/r1';
const RETRY = `POST ${RUN}/steps/s2/retry`;
const AD_VIDEO = 'w-ad-video';

const DONE = { id: 's1', stepOrder: 1, type: 'probe', status: 'completed', outputs: [], mode: 'inline' };
const FAILED = {
  id: 's2',
  stepOrder: 2,
  type: 'generate_script',
  status: 'error',
  errorCode: 'provider_busy',
  outputs: [],
  mode: 'remote',
  chargedCredits: 0,
  estimatedCredits: 12,
  failure: { category: 'unavailable', source: 'provider', retryable: true, recovery: 'retry' },
};

const run = (step: object = {}, extra: object = {}) => ({
  id: 'r1',
  workflowId: 'w1',
  status: 'error',
  steps: [DONE, { ...FAILED, ...step }],
  ...extra,
});

function renderCard(routes: Record<string, Handler> = {}) {
  const calls = stubApi({
    [`GET ${RUN}`]: { status: 200, body: run() },
    'GET /api/v1/capabilities': { status: 200, body: { adVideoWorkflowId: AD_VIDEO } },
    ...routes,
  });
  const view = renderRoute('/chat/:id', '/chat/c1', <RunCard runId="r1" />);
  return { ...view, posts: () => calls.filter((call) => call.method === 'POST') };
}

const openRetry = async () => {
  await userEvent.click(await screen.findByRole('button', { name: /^Retry this step: / }));
};
const confirm = () => userEvent.click(screen.getByRole('button', { name: 'Run step again' }));

describe('RetryStep', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('names the failing step with its message and runs it again only after the price was confirmed', async () => {
    const { posts } = renderCard({
      [RETRY]: {
        status: 200,
        body: run({ status: 'running', pickedUpAt: '2026-12-23T01:00:00Z' }, { status: 'running' }),
      },
    });

    const step = (await screen.findAllByRole('listitem'))[1];
    expect(step).toHaveTextContent(/: Error/);
    expect(step).toHaveTextContent('You can run this step again.');
    await openRetry();

    expect(screen.getByText('Estimated cost: 12 credits')).toBeInTheDocument();
    expect(screen.getByRole('group', { name: /^Retry this step: / })).toHaveFocus();
    expect(posts()).toEqual([]);

    await confirm();

    await waitFor(() => expect(screen.getAllByRole('listitem')[1]).toHaveTextContent(/: Running/));
    expect(posts()).toEqual([{ method: 'POST', path: `${RUN}/steps/s2/retry`, body: undefined }]);
    expect(screen.queryByRole('button', { name: /retry|again/i })).not.toBeInTheDocument();
    expect(screen.getByRole('region', { name: 'Run' })).toHaveFocus();
  });

  it('spends nothing on cancel', async () => {
    const { posts } = renderCard();
    await openRetry();

    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }));

    expect(screen.getByRole('button', { name: /^Retry this step: / })).toHaveFocus();
    expect(posts()).toEqual([]);
  });

  it('shows a price that moved and waits for another press', async () => {
    let credits = 12;
    const { posts } = renderCard({
      [`GET ${RUN}`]: () => ({ status: 200, body: run({ estimatedCredits: credits }) }),
      [RETRY]: { status: 200, body: run({ status: 'running' }, { status: 'running' }) },
    });
    await openRetry();
    credits = 20;

    await confirm();

    expect(await screen.findByRole('alert')).toHaveTextContent('The price changed to 20 credits.');
    expect(screen.getByText('Estimated cost: 20 credits')).toBeInTheDocument();
    expect(posts()).toEqual([]);

    await confirm();
    await waitFor(() => expect(posts()).toHaveLength(1));
  });

  it('sends the acknowledgement only after "Run anyway"', async () => {
    const refusal = { status: 402, code: 'INSUFFICIENT_CREDITS', balance: 5, required: 12, shortfall: 7 };
    const { posts } = renderCard({
      [RETRY]: () =>
        posts().length === 1
          ? { status: 402, body: refusal }
          : { status: 200, body: run({ status: 'running' }, { status: 'running' }) },
    });
    await openRetry();
    await confirm();

    await userEvent.click(await screen.findByRole('button', { name: 'Run anyway' }));

    await waitFor(() => expect(posts()).toHaveLength(2));
    expect(posts().map((call) => call.body)).toEqual([undefined, { acknowledgeCost: true }]);
  });

  it('asks again when the price rose after the refusal, even on "Run anyway"', async () => {
    const refusal = { status: 402, code: 'INSUFFICIENT_CREDITS', balance: 5, required: 12, shortfall: 7 };
    let credits = 12;
    const { posts } = renderCard({
      [`GET ${RUN}`]: () => ({ status: 200, body: run({ estimatedCredits: credits }) }),
      [RETRY]: { status: 402, body: refusal },
    });
    await openRetry();
    await confirm();
    const runAnyway = await screen.findByRole('button', { name: 'Run anyway' });
    credits = 20;

    await userEvent.click(runAnyway);

    expect(await screen.findByText('Estimated cost: 20 credits')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('The price changed to 20 credits.');
    expect(posts()).toHaveLength(1);
  });

  it('asks again when a background reload moved the price while the question was open', async () => {
    let credits = 12;
    const { posts, queryClient } = renderCard({
      [`GET ${RUN}`]: () => ({ status: 200, body: run({ estimatedCredits: credits }) }),
      [RETRY]: { status: 200, body: run({ status: 'running' }, { status: 'running' }) },
    });
    await openRetry();
    credits = 20;
    await act(() => queryClient.invalidateQueries({ queryKey: ['runs', 'r1'] }));

    await confirm();

    expect(await screen.findByRole('alert')).toHaveTextContent('The price changed to 20 credits.');
    expect(posts()).toEqual([]);
  });

  it('offers no retry while it is unknown whether the run is an Ad Video', async () => {
    const { queryClient } = renderCard({
      'GET /api/v1/capabilities': { status: 500, body: { status: 500 } },
    });

    expect(await screen.findAllByRole('listitem')).toHaveLength(2);
    await settled(queryClient);

    expect(screen.queryByRole('button', { name: /Retry this step/ })).not.toBeInTheDocument();
  });

  it('shows why the server refused and takes the retry away when it can never work', async () => {
    renderCard({ [RETRY]: { status: 409, body: { status: 409, code: 'workflow.runStep.attemptLimit' } } });
    await openRetry();
    await confirm();

    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Run step again' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open run' })).toHaveAttribute('href', '/runs/r1');
  });

  it.each([
    ['a retry cannot fix the step', run({ failure: { ...FAILED.failure, retryable: false, recovery: 'change_input' } })],
    ['the run was cancelled', run({}, { status: 'cancelled' })],
    ['the run is an Ad Video, which its own page handles', run({}, { workflowId: AD_VIDEO })],
  ])('offers no retry when %s', async (_, body) => {
    const { queryClient } = renderCard({ [`GET ${RUN}`]: { status: 200, body } });

    expect(await screen.findAllByRole('listitem')).toHaveLength(2);
    await settled(queryClient);

    expect(screen.queryByRole('button', { name: /Retry this step/ })).not.toBeInTheDocument();
  });
});
