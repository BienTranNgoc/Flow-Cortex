import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { BatchDetailPage } from './BatchDetailPage';
import { LIST_URL, ONE_URL, ROWS_URL, batch, callsTo, pageOf, row } from './batchesFixtures';

const FAILED_ROW = { rowIndex: 1, input: 'input 1', status: 'failed', errorMessage: 'Boom' } as const;
const ROWS = pageOf([row(0), FAILED_ROW], 2, 0, 50);

function renderPage(handlers: Record<string, Handler> = {}) {
  const calls = stubApi({
    [`GET ${ONE_URL}`]: { status: 200, body: batch() },
    [`GET ${ROWS_URL}`]: ROWS,
    [`GET ${LIST_URL}`]: pageOf([batch()]),
    ...handlers,
  });
  const view = renderRoute('/runs/batches/:batchId', '/runs/batches/b1', <BatchDetailPage />);
  return { calls, ...view };
}

const finishedWithFailures = (status: 'completed_with_errors' | 'cancelled') =>
  batch({ status, failedRows: 2, runningRows: 0, pendingRows: 0, completedRows: 8, finishedAt: '2026-11-16T02:00:00Z' });

/** Lets pending promises settle without moving the clock. */
async function flush() {
  await act(async () => {
    for (let i = 0; i < 60; i += 1) await vi.advanceTimersByTimeAsync(0);
  });
}

async function advance(ms: number) {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
  });
  await flush();
}

describe('BatchDetailPage', () => {
  let restore: () => void;
  beforeEach(() => {
    restore = stubModalDialog();
  });
  afterEach(() => {
    restore();
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  it.each([
    ['running', batch(), ['Pause', 'Cancel batch']],
    ['paused', batch({ status: 'paused', pauseReason: 'member' }), ['Resume', 'Cancel batch']],
    ['completed', batch({ status: 'completed', failedRows: 0, finishedAt: '2026-11-16T02:00:00Z' }), []],
    ['completed_with_errors', finishedWithFailures('completed_with_errors'), ['Retry failed rows']],
    ['cancelled', batch({ status: 'cancelled', cancelReason: 'member', failedRows: 0, finishedAt: '2026-11-16T02:00:00Z' }), []],
  ] as const)('shows exactly the actions of a %s batch', async (_status, body, expected) => {
    renderPage({ [`GET ${ONE_URL}`]: { status: 200, body } });
    await screen.findByRole('progressbar');
    await waitFor(() => expect(screen.getByRole('table')).toBeInTheDocument());
    const group = screen.getByRole('group', { name: 'Batch actions' });

    await waitFor(() =>
      expect(within(group).queryAllByRole('button').map((button) => button.textContent)).toEqual([
        ...expected,
      ]),
    );
  });

  it('stops reading the batch once it answers completed', async () => {
    vi.useFakeTimers();
    let reads = 0;
    renderPage({
      [`GET ${ONE_URL}`]: () => {
        reads += 1;
        return {
          status: 200,
          body: reads === 1 ? batch() : batch({ status: 'completed', finishedAt: '2026-11-16T02:00:00Z', failedRows: 0 }),
        };
      },
    });
    await flush();
    expect(callsTo(ONE_URL)).toBe(1);

    await advance(5000);
    expect(callsTo(ONE_URL)).toBe(2);

    await advance(5000);
    await advance(5000);
    expect(callsTo(ONE_URL)).toBe(2);
  });

  it('announces "4 of 10 rows completed" when the completed count goes from 3 to 4', async () => {
    vi.useFakeTimers();
    let reads = 0;
    renderPage({
      [`GET ${ONE_URL}`]: () => {
        reads += 1;
        return { status: 200, body: reads === 1 ? batch() : batch({ completedRows: 4, pendingRows: 3 }) };
      },
    });
    await flush();
    const region = document.querySelector('p.visually-hidden[aria-live]');
    expect(region).toHaveAttribute('aria-live', 'polite');
    expect(region).toBeEmptyDOMElement();

    await advance(5000);
    // The answer of the second read arrives a few ticks after the request.
    await advance(50);

    expect(region).toHaveTextContent('4 of 10 rows completed');
  });

  it('tells an auto-paused batch why, with a link to top up', async () => {
    renderPage({
      [`GET ${ONE_URL}`]: {
        status: 200,
        body: batch({ status: 'paused', pauseReason: 'insufficientCredits' }),
      },
    });

    expect(await screen.findByText(/Paused because your credits ran out/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Top up credits' })).toHaveAttribute('href', '/profile');
  });

  it('disables Retry after 409 alreadyRetried and links to the batch whose parentBatchId is this one', async () => {
    // The retry is made elsewhere between the page load and the click: the first look-up of the
    // workflow's batches finds none, the one after the 409 finds it.
    let lists = 0;
    renderPage({
      [`GET ${ONE_URL}`]: { status: 200, body: finishedWithFailures('completed_with_errors') },
      [`GET ${LIST_URL}`]: () => {
        lists += 1;
        return lists === 1 ? pageOf([batch()]) : pageOf([batch({ id: 'b2', parentBatchId: 'b1' }), batch()]);
      },
      'POST /api/v1/batches/b1/retry': { status: 409, body: { status: 409, detail: 'retried as b2' } },
    });
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Retry failed rows' }));

    expect(await screen.findByText('This batch was already retried.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Retry failed rows' })).toBeDisabled();
    expect(screen.getByRole('link', { name: 'Open the retry batch' })).toHaveAttribute(
      'href',
      '/runs/batches/b2',
    );
  });

  it('shows no Retry and a link to the retry batch when one already exists', async () => {
    renderPage({
      [`GET ${ONE_URL}`]: { status: 200, body: finishedWithFailures('completed_with_errors') },
      [`GET ${LIST_URL}`]: pageOf([batch({ id: 'b2', parentBatchId: 'b1' }), batch()]),
    });

    expect(await screen.findByRole('link', { name: 'Open the retry batch' })).toHaveAttribute(
      'href',
      '/runs/batches/b2',
    );
    expect(screen.queryByRole('button', { name: 'Retry failed rows' })).not.toBeInTheDocument();
  });

  it('opens the new batch after a retry answers 201', async () => {
    renderPage({
      [`GET ${ONE_URL}`]: { status: 200, body: finishedWithFailures('completed_with_errors') },
      'POST /api/v1/batches/b1/retry': {
        status: 201,
        body: batch({ id: 'b2', name: 'Retry of leads', parentBatchId: 'b1' }),
      },
      'GET /api/v1/batches/b2': { status: 200, body: batch({ id: 'b2', name: 'Retry of leads' }) },
      'GET /api/v1/batches/b2/rows': pageOf([], 0, 0, 50),
    });
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Retry failed rows' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Retry of leads' })).toBeInTheDocument();
  });

  it('asks before a retry sends messages again', async () => {
    let posts = 0;
    const { calls } = renderPage({
      [`GET ${ONE_URL}`]: { status: 200, body: finishedWithFailures('completed_with_errors') },
      'POST /api/v1/batches/b1/retry': () => {
        posts += 1;
        return posts === 1
          ? {
              status: 422,
              body: { status: 422, code: 'DELIVERY_REPEAT_UNCONFIRMED', detail: 'Step 1 may have sent its message.' },
            }
          : { status: 201, body: batch({ id: 'b2', name: 'Retry of leads', parentBatchId: 'b1' }) };
      },
      'GET /api/v1/batches/b2': { status: 200, body: batch({ id: 'b2', name: 'Retry of leads' }) },
      'GET /api/v1/batches/b2/rows': pageOf([], 0, 0, 50),
    });
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Retry failed rows' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Step 1 may have sent its message.');
    await user.click(screen.getByRole('button', { name: 'Send them again' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Retry of leads' })).toBeInTheDocument();
    expect(calls.filter((call) => call.method === 'POST').map((call) => call.body)).toEqual([
      undefined,
      { acknowledgeRepeat: true },
    ]);
  });

  it('refetches a stale batch after Pause answers 409 and says its current status', async () => {
    let reads = 0;
    renderPage({
      [`GET ${ONE_URL}`]: () => {
        reads += 1;
        return {
          status: 200,
          body: reads === 1 ? batch() : batch({ status: 'completed', finishedAt: '2026-11-16T02:00:00Z', failedRows: 0 }),
        };
      },
      'POST /api/v1/batches/b1/pause': { status: 409, body: { status: 409, detail: 'Only a running batch can be paused.' } },
    });
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Pause' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('This batch is now Completed.');
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Pause' })).not.toBeInTheDocument());
  });

  it('offers only the top-up link, never "Run anyway", when a retry answers 402', async () => {
    renderPage({
      [`GET ${ONE_URL}`]: { status: 200, body: finishedWithFailures('completed_with_errors') },
      'POST /api/v1/batches/b1/retry': {
        status: 402,
        body: { status: 402, detail: 'x', code: 'INSUFFICIENT_CREDITS', balance: 5, required: 10, shortfall: 5 },
      },
    });
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Retry failed rows' }));

    expect(await screen.findByText('Not enough credits for this batch.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Top up credits' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Run anyway' })).not.toBeInTheDocument();
  });

  it('removes Retry after 422 noFailedRows and says why', async () => {
    renderPage({
      [`GET ${ONE_URL}`]: { status: 200, body: finishedWithFailures('completed_with_errors') },
      'POST /api/v1/batches/b1/retry': {
        status: 422,
        body: { status: 422, detail: 'x', code: 'workflow.batch.noFailedRows' },
      },
    });
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Retry failed rows' }));

    expect(await screen.findByText('This batch has no failed rows left to retry.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Retry failed rows' })).not.toBeInTheDocument();
  });

  it('shows an error block with a link to the list and no Retry when the batch is missing', async () => {
    renderPage({
      [`GET ${ONE_URL}`]: { status: 404, body: { status: 404, detail: 'Batch not found: b1' } },
    });

    expect(await screen.findByText('This batch does not exist.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open the batch list' })).toHaveAttribute('href', '/runs/batches');
    expect(screen.queryByRole('button', { name: 'Retry' })).not.toBeInTheDocument();
  });

  it('cancels only after the confirmation and writes the answer into the page', async () => {
    const calls = renderPage({
      'POST /api/v1/batches/b1/cancel': {
        status: 200,
        body: batch({ status: 'cancelled', cancelReason: 'member', finishedAt: '2026-11-16T02:00:00Z', failedRows: 0 }),
      },
    }).calls;
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Cancel batch' }));
    const dialog = await screen.findByRole('dialog', { name: 'Cancel this batch?' });
    expect(calls.some((call) => call.path.endsWith('/cancel'))).toBe(false);
    await user.click(within(dialog).getByRole('button', { name: 'Cancel batch' }));

    expect(await screen.findByText('You cancelled this batch.')).toBeInTheDocument();
    expect(calls.filter((call) => call.path.endsWith('/cancel'))).toHaveLength(1);
  });

  it('lists the rows with their status, error and a link to the run, 50 per page', async () => {
    renderPage();

    const table = await screen.findByRole('table');

    expect(within(table).getByText('input 0')).toBeInTheDocument();
    expect(within(table).getByText('Boom')).toBeInTheDocument();
    expect(within(table).getByRole('link', { name: 'Open the run' })).toHaveAttribute(
      'href',
      '/workflows/w1/runs/r0',
    );
    expect(String(vi.mocked(fetch).mock.calls.find((c) => String(c[0]).includes('/rows'))?.[0])).toContain(
      'size=50',
    );
  });
});
