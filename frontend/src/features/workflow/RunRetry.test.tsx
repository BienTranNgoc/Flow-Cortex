import {
  setToken,
  type EventStreamOptions,
  type RunResponse,
  type RunStepResponse,
} from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, useLocation } from 'react-router-dom';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { stubMatchMedia } from '../../test/matchMedia';
import { RetryRunControl } from './RetryRunControl';
import { RunProgressPage } from './RunProgressPage';

vi.mock('@flow-cortex/api-client', async (importOriginal) => ({
  ...(await importOriginal<object>()),
  openEventStream: (_options: EventStreamOptions) => ({ close: () => undefined }),
}));

function step(order: number, status: string): RunStepResponse {
  return {
    id: `s${order}`,
    stepOrder: order,
    type: 'echo',
    mode: 'inline',
    status: status as NonNullable<RunStepResponse['status']>,
    attempt: 1,
    deliveryCount: 0,
    outputs: [],
    children: [],
    editable: false,
    editableFields: [],
    editRevision: 1,
  };
}

// Steps 1 and 2 completed, step 3 failed, step 4 never started.
const STEPS = [step(1, 'completed'), step(2, 'completed'), step(3, 'error'), step(4, 'pending')];

function run(status: string, steps = STEPS, id = 'r1'): RunResponse {
  return { id, workflowId: 'w1', status, input: 'in', steps, insightPending: false } as RunResponse;
}

function Where() {
  return <p data-testid="where">{useLocation().pathname}</p>;
}

function renderControl() {
  return renderRoute(
    '/',
    '/',
    <RetryRunControl runId="r1" workflowId="w1" steps={STEPS} />,
    <Route path="/workflows/:workflowId/runs/:runId" element={<Where />} />,
  );
}

const RETRY = 'POST /api/v1/runs/r1/retry';

describe('Retry run', () => {
  beforeEach(() => {
    setToken('t', true);
    // The run page mounts React Flow, which observes sizes; jsdom has no ResizeObserver.
    vi.stubGlobal(
      'ResizeObserver',
      class {
        observe() {}
        unobserve() {}
        disconnect() {}
      },
    );
  });
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('offers the steps whose earlier steps all completed for a run of four steps', () => {
    stubApi({});
    renderControl();

    const select = screen.getByRole('combobox', { name: 'From step' });
    const options = within(select)
      .getAllByRole('option')
      .map((option) => option.textContent);

    expect(options).toHaveLength(4);
    expect(options[0]).toBe('The first step that did not complete');
    expect(options.slice(1).join(' ')).toMatch(/Step 1.*Step 2.*Step 3/);
    expect(options.join(' ')).not.toContain('Step 4');
  });

  it('sends fromStepOrder 3 and opens the new run', async () => {
    const calls = stubApi({ [RETRY]: { status: 200, body: run('running', STEPS, 'r2') } });
    renderControl();
    const user = userEvent.setup();

    await user.selectOptions(screen.getByRole('combobox', { name: 'From step' }), '3');
    await user.click(screen.getByRole('button', { name: 'Retry run' }));

    expect(await screen.findByTestId('where')).toHaveTextContent('/workflows/w1/runs/r2');
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({ fromStepOrder: 3 });
  });

  it('shows no control on a running run', async () => {
    stubMatchMedia(true);
    stubApi({
      'GET /api/v1/runs/r1': { status: 200, body: run('running') },
      'GET /api/v1/runs/r1/inputs': { status: 200, body: [] },
    });
    renderRoute(
      '/workflows/:workflowId/runs/:runId',
      '/workflows/w1/runs/r1',
      <main>
        <RunProgressPage />
      </main>,
    );

    await screen.findByRole('heading', { level: 1 });
    await waitFor(() =>
      expect(screen.queryByRole('button', { name: 'Retry run' })).not.toBeInTheDocument(),
    );
  });

  it('shows the control on a finished run, beside where the stop control would be', async () => {
    stubMatchMedia(true);
    stubApi({
      'GET /api/v1/runs/r1': { status: 200, body: run('error') },
      'GET /api/v1/runs/r1/inputs': { status: 200, body: [] },
    });
    renderRoute(
      '/workflows/:workflowId/runs/:runId',
      '/workflows/w1/runs/r1',
      <main>
        <RunProgressPage />
      </main>,
    );

    expect(await screen.findByRole('button', { name: 'Retry run' })).toBeInTheDocument();
  });

  it('resends with the acknowledgement after "Run anyway" on a 402', async () => {
    let posts = 0;
    const calls = stubApi({
      [RETRY]: () => {
        posts += 1;
        return posts === 1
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
          : { status: 200, body: run('running', STEPS, 'r2') };
      },
      'GET /api/v1/credits/balance': { status: 200, body: { balance: 5, granted: 5 } },
    });
    renderControl();
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'Retry run' }));
    await user.click(await screen.findByRole('button', { name: 'Run anyway' }));

    await waitFor(() => expect(screen.getByTestId('where')).toHaveTextContent('/runs/r2'));
    const bodies = calls.filter((call) => call.method === 'POST').map((call) => call.body);
    expect(bodies).toEqual([undefined, { acknowledgeCost: true }]);
  });

  it('says a message was already sent and sends it again only after the member confirms', async () => {
    const refusals = [
      { status: 402, body: { status: 402, code: 'INSUFFICIENT_CREDITS', balance: 5, required: 10, shortfall: 5 } },
      {
        status: 422,
        body: { status: 422, code: 'DELIVERY_REPEAT_UNCONFIRMED', detail: 'Step 3 already sent its message.' },
      },
    ];
    const calls = stubApi({
      [RETRY]: () => refusals.shift() ?? { status: 200, body: run('running', STEPS, 'r2') },
      'GET /api/v1/credits/balance': { status: 200, body: { balance: 5, granted: 5 } },
    });
    renderControl();
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'Retry run' }));
    await user.click(await screen.findByRole('button', { name: 'Run anyway' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Step 3 already sent its message.');
    await user.click(screen.getByRole('button', { name: 'Send it again' }));

    await waitFor(() => expect(screen.getByTestId('where')).toHaveTextContent('/runs/r2'));
    expect(calls.filter((call) => call.method === 'POST').map((call) => call.body)).toEqual([
      undefined,
      { acknowledgeCost: true },
      { acknowledgeCost: true, acknowledgeRepeat: true },
    ]);
  });

  it('drops the question when another start step is chosen', async () => {
    stubApi({
      [RETRY]: {
        status: 422,
        body: { status: 422, code: 'DELIVERY_REPEAT_UNCONFIRMED', detail: 'Step 3 already sent its message.' },
      },
    });
    renderControl();
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'Retry run' }));
    await screen.findByRole('button', { name: 'Send it again' });
    await user.selectOptions(screen.getByRole('combobox', { name: 'From step' }), '1');

    await waitFor(() =>
      expect(screen.queryByRole('button', { name: 'Send it again' })).not.toBeInTheDocument(),
    );
  });

  it('shows WORKFLOW_RETRY_FROM_INVALID under the select', async () => {
    stubApi({
      [RETRY]: {
        status: 422,
        body: {
          status: 422,
          code: 'WORKFLOW_RETRY_FROM_INVALID',
          detail: 'server text',
          errors: { fromStepOrder: 'server text' },
        },
      },
    });
    renderControl();

    await userEvent.setup().click(screen.getByRole('button', { name: 'Retry run' }));

    const message = await screen.findByText('Choose a step whose earlier steps all completed.');
    expect(screen.getByRole('combobox', { name: 'From step' })).toHaveAttribute(
      'aria-describedby',
      message.id,
    );
  });

  it('hides "Retry run" and keeps the message when the workflow of the run is gone (S5-18)', async () => {
    stubApi({
      [RETRY]: { status: 404, body: { status: 404, code: 'workflow.notFound', detail: 'x' } },
      'GET /api/v1/runs/r1': { status: 200, body: run('error') },
    });
    renderControl();

    await userEvent.setup().click(screen.getByRole('button', { name: 'Retry run' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'The workflow of this run no longer exists.',
    );
    expect(screen.queryByRole('button', { name: 'Retry run' })).not.toBeInTheDocument();
    expect(screen.queryByRole('combobox', { name: 'From step' })).not.toBeInTheDocument();
  });

  it('replaces the run page with the error block once the run is read again and is gone (S5-3)', async () => {
    let gone = false;
    stubApi({
      'GET /api/v1/runs/r1': () =>
        gone
          ? { status: 404, body: { status: 404, code: 'workflow.run.notFound', detail: 'gone' } }
          : { status: 200, body: run('error') },
      'GET /api/v1/runs/r1/inputs': { status: 200, body: [] },
    });
    stubMatchMedia(true);
    const { queryClient } = renderRoute(
      '/workflows/:workflowId/runs/:runId',
      '/workflows/w1/runs/r1',
      <main>
        <RunProgressPage />
      </main>,
    );
    expect(await screen.findByRole('button', { name: 'Retry run' })).toBeInTheDocument();

    // What useRunResume does after a step call answers 404 workflow.run.notFound.
    gone = true;
    await queryClient.invalidateQueries({ queryKey: ['runs', 'r1'], exact: true });

    expect(await screen.findByText('gone')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Retry run' })).not.toBeInTheDocument();
  });
});
