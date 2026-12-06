import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { workflow } from '../workflow/versions/versionsFixtures';
import { SchedulePanel } from './SchedulePanel';
import {
  FEATURES_URL,
  FIRES_URL,
  SCHEDULES_ON,
  SCHEDULE_URL,
  firesPage,
  paused,
  requestedUrls,
  schedule,
} from './schedulesFixtures';

const NO_SCHEDULE = { status: 404, body: { status: 404, detail: 'No schedule found' } };

function routes(extra: Record<string, Handler> = {}): Record<string, Handler> {
  return {
    [`GET ${FEATURES_URL}`]: SCHEDULES_ON,
    [`GET ${SCHEDULE_URL}`]: { status: 200, body: schedule() },
    [`GET ${FIRES_URL}`]: firesPage([]),
    ...extra,
  };
}

function renderPanel() {
  return renderRoute('/', '/', <SchedulePanel workflow={workflow(true)} productVideo={false} />);
}

function problem(status: number, extra: Record<string, unknown> = {}) {
  return { status, body: { status, detail: 'server text', ...extra } };
}

function count(path: string, method = 'GET'): number {
  return vi
    .mocked(fetch)
    .mock.calls.filter(
      (call) =>
        String(call[0]).split('?')[0] === path &&
        ((call[1] as RequestInit | undefined)?.method ?? 'GET') === method,
    ).length;
}

describe('SchedulePanel refusals', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('shows a field error under the time select and keeps the other values', async () => {
    stubApi(
      routes({
        [`GET ${SCHEDULE_URL}`]: NO_SCHEDULE,
        [`PUT ${SCHEDULE_URL}`]: problem(400, { errors: { time: 'Pick a quarter hour.' } }),
      }),
    );
    renderPanel();
    const user = userEvent.setup();

    const input = await screen.findByLabelText('Input for each run (optional)');
    await user.type(input, 'keep me');
    await user.selectOptions(screen.getByLabelText('Repeat'), 'weekly');
    await user.click(screen.getByRole('button', { name: 'Save schedule' }));

    const field = (await screen.findByText('Pick a quarter hour.')).closest('.sched-field')!;
    expect(within(field as HTMLElement).getByLabelText('Time')).toBeInTheDocument();
    expect(screen.getByLabelText('Input for each run (optional)')).toHaveValue('keep me');
    expect(screen.getByLabelText('Repeat')).toHaveValue('weekly');
  });

  it('offers "Turn on cost acknowledgement" for a run-now refused for credits with a positive balance, and no Run anyway', async () => {
    const calls = stubApi(
      routes({
        [`POST ${SCHEDULE_URL}/run-now`]: problem(402, {
          code: 'INSUFFICIENT_CREDITS',
          balance: 5,
          required: 10,
          shortfall: 5,
        }),
        [`PUT ${SCHEDULE_URL}`]: { status: 200, body: schedule({ acknowledgeCost: true }) },
      }),
    );
    renderPanel();
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Run now' }));
    expect(await screen.findByText('Not enough credits to run this now.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Run anyway' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Top up credits' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Turn on cost acknowledgement' }));

    await waitFor(() => expect(calls.some((call) => call.method === 'PUT')).toBe(true));
    expect(calls.find((call) => call.method === 'PUT')?.body).toMatchObject({
      frequency: 'daily',
      acknowledgeCost: true,
    });
    await waitFor(() =>
      expect(screen.queryByText('Not enough credits to run this now.')).not.toBeInTheDocument(),
    );
  });

  it('offers the top-up link and no acknowledgement action for a run-now refused with a zero balance', async () => {
    stubApi(
      routes({
        [`POST ${SCHEDULE_URL}/run-now`]: problem(402, {
          code: 'INSUFFICIENT_CREDITS',
          balance: 0,
          required: 10,
          shortfall: 10,
        }),
      }),
    );
    renderPanel();
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Run now' }));

    expect(await screen.findByRole('link', { name: 'Top up credits' })).toHaveAttribute('href', '/profile');
    expect(screen.queryByRole('button', { name: 'Turn on cost acknowledgement' })).not.toBeInTheDocument();
  });

  it('says an upload-start workflow cannot run on a schedule and hides the form', async () => {
    stubApi(
      routes({
        [`GET ${SCHEDULE_URL}`]: NO_SCHEDULE,
        [`PUT ${SCHEDULE_URL}`]: problem(422),
      }),
    );
    renderPanel();
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Save schedule' }));

    expect(
      await screen.findByText(
        'This workflow starts from an uploaded file, so it cannot run on a schedule.',
      ),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Save schedule' })).not.toBeInTheDocument();
  });

  it('shows the server detail and Step 2 as the first failing step of a resume refused as incomplete', async () => {
    stubApi(
      routes({
        [`GET ${SCHEDULE_URL}`]: { status: 200, body: paused() },
        [`POST ${SCHEDULE_URL}/resume`]: problem(422, {
          code: 'WORKFLOW_INCOMPLETE',
          detail: 'Step 2 is missing a prompt',
          errors: { step3: 'x', step2: 'y' },
        }),
      }),
    );
    renderPanel();
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Resume' }));

    const alert = await screen.findByText(
      'This workflow cannot run yet: step 2 is not fully configured.',
    );
    expect(alert.closest('[role="alert"]')).toHaveTextContent('Step 2 is missing a prompt');
  });

  it('refetches the schedule and explains a pause that finds it gone', async () => {
    let reads = 0;
    stubApi(
      routes({
        [`GET ${SCHEDULE_URL}`]: () => {
          reads += 1;
          return reads === 1 ? { status: 200, body: schedule() } : NO_SCHEDULE;
        },
        [`POST ${SCHEDULE_URL}/pause`]: problem(404),
      }),
    );
    renderPanel();
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Pause' }));

    expect(await screen.findByText('This schedule no longer exists.')).toBeInTheDocument();
    await waitFor(() => expect(reads).toBe(2));
    expect(await screen.findByText('No schedule yet.')).toBeInTheDocument();
  });

  it('shows an error block with Retry when the schedule read fails, and Retry sends only that read', async () => {
    let reads = 0;
    stubApi(
      routes({
        [`GET ${SCHEDULE_URL}`]: () => {
          reads += 1;
          return reads === 1 ? problem(500) : { status: 200, body: schedule() };
        },
      }),
    );
    renderPanel();
    const user = userEvent.setup();

    expect(await screen.findByText('Something went wrong. Try again.')).toBeInTheDocument();
    const firesBefore = count(FIRES_URL);
    await user.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByRole('button', { name: 'Pause' })).toBeInTheDocument();
    expect(count(SCHEDULE_URL)).toBe(2);
    expect(count(FIRES_URL)).toBe(firesBefore);
  });

  it('removes the panel and reads the features again when a call answers 503 on a read-only route', async () => {
    stubApi(
      routes({
        [`POST ${SCHEDULE_URL}/pause`]: problem(503, { detail: 'turned off' }),
      }),
    );
    renderPanel();
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Pause' }));

    await waitFor(() => expect(screen.queryByRole('heading', { name: 'Run on a schedule' })).not.toBeInTheDocument());
    await waitFor(() => expect(count(FEATURES_URL)).toBe(2));
  });

  it('shows an alert with Retry for a 503 on run-now and reads the features again', async () => {
    let attempts = 0;
    stubApi(
      routes({
        [`POST ${SCHEDULE_URL}/run-now`]: () => {
          attempts += 1;
          return attempts === 1 ? problem(503) : { status: 201, body: { id: 'r1', workflowId: 'w1' } };
        },
      }),
    );
    renderPanel();
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Run now' }));

    expect(
      await screen.findByText('Running is unavailable right now. Try again later.'),
    ).toBeInTheDocument();
    await waitFor(() => expect(count(FEATURES_URL)).toBe(2));
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    await waitFor(() => expect(attempts).toBe(2));
    expect(requestedUrls().filter((url) => url.endsWith('/run-now'))).toHaveLength(2);
  });
});
