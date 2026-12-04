import { setToken, type RunResponse, type RunStepResponse } from '@flow-cortex/api-client';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { StepFailureActions } from './StepFailureActions';

function step(overrides: Partial<RunStepResponse> = {}): RunStepResponse {
  return {
    id: 's1',
    stepOrder: 1,
    type: 'echo',
    mode: 'inline',
    status: 'error',
    attempt: 1,
    deliveryCount: 0,
    outputs: [],
    children: [],
    editable: false,
    editableFields: [],
    editRevision: 1,
    failure: { category: 'timeout', source: 'system', retryable: true, recovery: 'retry' },
    ...overrides,
  };
}

// A step that has not started carries no failure.
function pending(overrides: Partial<RunStepResponse> = {}): RunStepResponse {
  const { failure: _failure, ...rest } = step({ status: 'pending', ...overrides });
  return rest;
}

function run(steps: RunStepResponse[], status = 'running'): RunResponse {
  return { id: 'r1', workflowId: 'w1', status, input: 'in', steps, insightPending: false };
}

const RETRY = 'POST /api/v1/runs/r1/steps/s1/retry';
const RESET = 'POST /api/v1/runs/r1/steps/s1/reset';
const EXECUTE = 'POST /api/v1/runs/r1/steps/s1/execute';
const BALANCE = 'GET /api/v1/credits/balance';
const BALANCE_STUB = { status: 200, body: { balance: 100, granted: 100 } };

function renderActions(
  target: RunStepResponse,
  options: { steps?: RunStepResponse[]; runStatus?: string; productVideo?: boolean } = {},
) {
  return renderRoute(
    '/',
    '/',
    <StepFailureActions
      runId="r1"
      step={target}
      steps={options.steps ?? [target]}
      runStatus={options.runStatus ?? 'error'}
      workflowId="w1"
      isProductVideo={options.productVideo ?? false}
    />,
  );
}

const names = () => screen.queryAllByRole('button').map((button) => button.textContent);

describe('StepFailureActions', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('shows Retry and Reset for a retryable failure and only Reset when the recovery is not a retry', () => {
    stubApi({});
    const { unmount } = renderActions(step());
    expect(names()).toEqual(['Retry', 'Reset']);
    unmount();

    renderActions(
      step({
        failure: { category: 'timeout', source: 'system', retryable: true, recovery: 'top_up' },
      }),
    );
    expect(names()).toEqual(['Reset']);
  });

  it('shows nothing for a failure that a retry cannot fix', () => {
    stubApi({});
    renderActions(
      step({
        failure: {
          category: 'validation',
          source: 'user',
          retryable: false,
          recovery: 'change_input',
        },
      }),
    );

    expect(names()).toEqual([]);
  });

  it('shows nothing for a human step or a Product Video run', () => {
    stubApi({});
    const { unmount } = renderActions(step({ type: 'APPROVAL_CHECKPOINT' }));
    expect(names()).toEqual([]);
    unmount();

    renderActions(step(), { productVideo: true });
    expect(names()).toEqual([]);
  });

  it('shows Execute for the first pending step of a failed run, and not for a later one', () => {
    stubApi({});
    const first = pending();
    const second = pending({ id: 's2', stepOrder: 2 });
    const { unmount } = renderActions(first, { steps: [first, second] });
    expect(names()).toEqual(['Execute']);
    unmount();

    renderActions(second, { steps: [first, second] });
    expect(names()).toEqual([]);
  });

  it('retries with no body, writes the answer into the run cache and refreshes the balance', async () => {
    const calls = stubApi({
      [RETRY]: { status: 200, body: run([step({ status: 'pending', attempt: 2 })]) },
      [BALANCE]: BALANCE_STUB,
    });
    const { queryClient } = renderActions(step());
    queryClient.setQueryData(['credits', 'balance'], { balance: 1, granted: 1 });

    await userEvent.setup().click(screen.getByRole('button', { name: 'Retry' }));

    await waitFor(() =>
      expect(queryClient.getQueryData<RunResponse>(['runs', 'r1'])?.steps?.[0]?.attempt).toBe(2),
    );
    expect(calls.find((call) => call.method === 'POST')?.body).toBeUndefined();
    expect(queryClient.getQueryState(['credits', 'balance'])?.isInvalidated).toBe(true);
  });

  it('resets once, leaves the run failed in the cache, and the reset step then offers one execute', async () => {
    const reset = pending();
    const calls = stubApi({
      [RESET]: { status: 200, body: run([reset], 'error') },
      [EXECUTE]: { status: 200, body: run([reset], 'running') },
      [BALANCE]: BALANCE_STUB,
    });
    const first = renderActions(step());
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'Reset' }));
    await waitFor(() =>
      expect(first.queryClient.getQueryData<RunResponse>(['runs', 'r1'])?.steps?.[0]?.status).toBe(
        'pending',
      ),
    );
    expect(first.queryClient.getQueryData<RunResponse>(['runs', 'r1'])?.status).toBe('error');
    first.unmount();

    renderActions(reset);
    await user.click(screen.getByRole('button', { name: 'Execute' }));

    await waitFor(() =>
      expect(calls.filter((call) => call.path.endsWith('/execute'))).toHaveLength(1),
    );
    expect(calls.filter((call) => call.path.endsWith('/reset'))).toHaveLength(1);
  });

  it('sends the acknowledgement only after "Run anyway" on a 402 with a positive balance', async () => {
    const calls = stubApi({
      [RETRY]: () =>
        calls.filter((call) => call.method === 'POST').length === 1
          ? {
              status: 402,
              body: {
                status: 402,
                code: 'INSUFFICIENT_CREDITS',
                balance: 5,
                required: 10,
                shortfall: 5,
              },
            }
          : { status: 200, body: run([step({ status: 'pending', attempt: 2 })]) },
      [BALANCE]: BALANCE_STUB,
    });
    renderActions(step());
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'you have 5, this run needs 10 (short 5)',
    );
    await user.click(screen.getByRole('button', { name: 'Run anyway' }));

    await waitFor(() => expect(calls.filter((call) => call.method === 'POST')).toHaveLength(2));
    const posts = calls.filter((call) => call.method === 'POST');
    expect(posts[0]?.body).toBeUndefined();
    expect(posts[1]?.body).toEqual({ acknowledgeCost: true });
  });

  it('offers the top-up link and no "Run anyway" for a zero balance', async () => {
    stubApi({
      [RETRY]: {
        status: 402,
        body: {
          status: 402,
          code: 'INSUFFICIENT_CREDITS',
          balance: 0,
          required: 10,
          shortfall: 10,
        },
      },
    });
    renderActions(step());

    await userEvent.setup().click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByRole('link', { name: 'Top up your credits' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Run anyway' })).not.toBeInTheDocument();
  });

  it('disables all three buttons with aria-busy while a request is pending and sends no second one', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const calls = stubApi({
      [RETRY]: async () => {
        await gate;
        return { status: 200, body: run([step({ status: 'pending' })]) };
      },
      [BALANCE]: BALANCE_STUB,
    });
    renderActions(step());
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'Retry' }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Reset' })).toBeDisabled());

    for (const button of screen.getAllByRole('button')) {
      expect(button).toHaveAttribute('aria-busy', 'true');
      expect(button).toBeDisabled();
    }
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    release();
    await waitFor(() => expect(calls.filter((call) => call.method === 'POST')).toHaveLength(1));
  });

  it('hides Retry after the server says a retry cannot fix the step', async () => {
    stubApi({
      [RETRY]: {
        status: 409,
        body: { status: 409, code: 'workflow.runStep.notRetryable', detail: 'x' },
      },
      'GET /api/v1/runs/r1': { status: 200, body: run([step()]) },
    });
    renderActions(step());

    await userEvent.setup().click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('a retry cannot fix');
    expect(screen.queryByRole('button', { name: 'Retry' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Reset' })).toBeInTheDocument();
  });

  it('hides every action and reads the run again when the run is gone (S5-3)', async () => {
    stubApi({
      [RETRY]: { status: 404, body: { status: 404, code: 'workflow.run.notFound', detail: 'x' } },
    });
    const { queryClient } = renderActions(step());
    queryClient.setQueryData(['runs', 'r1'], run([step()]));

    await userEvent.setup().click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('This run does not exist.');
    expect(screen.queryByRole('button', { name: 'Retry' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Reset' })).not.toBeInTheDocument();
    expect(queryClient.getQueryState(['runs', 'r1'])?.isInvalidated).toBe(true);
  });
});
