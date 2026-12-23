import type {
  ScheduleFireResponse,
  ScheduleListItem,
  ScheduleResponse,
  SetScheduleRequest,
} from '@flow-cortex/api-client';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Link, MemoryRouter, Route, Routes, useParams } from 'react-router-dom';
import type { FakeReply, RecordedCall } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { workflow } from '../workflow/versions/versionsFixtures';
import { SchedulePanel } from './SchedulePanel';
import { SchedulesPage } from './SchedulesPage';
import {
  FEATURES_URL,
  FIRES_URL,
  SCHEDULES_ON,
  SCHEDULE_URL,
  fire,
  firesPage,
  schedule,
} from './schedulesFixtures';

const LIST_URL = '/api/v1/schedules';
const WORKFLOW_NAME = 'Daily digest';
const WORKFLOW = workflow(true, { id: 'w1', name: WORKFLOW_NAME });
const NO_SCHEDULE: FakeReply = { status: 404, body: { status: 404, detail: 'No schedule found' } };

interface Deferred<T> {
  promise: Promise<T>;
  resolve: (value: T) => void;
}

function deferred<T>(): Deferred<T> {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((res) => {
    resolve = res;
  });
  return { promise, resolve };
}

class ScheduleStore {
  current: ScheduleResponse | null;
  fires: ScheduleFireResponse[] = [];
  calls: RecordedCall[] = [];
  private overrides = new Map<string, () => FakeReply | Promise<FakeReply>>();
  private runCounter = 0;

  constructor(initial: ScheduleResponse | null = null) {
    this.current = initial;
  }

  once(key: string, handler: () => FakeReply | Promise<FakeReply>) {
    this.overrides.set(key, handler);
  }

  stub(): void {
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: string, init?: RequestInit) => {
        const method = init?.method ?? 'GET';
        const url = new URL(input, 'http://localhost');
        const path = url.pathname;
        const body = typeof init?.body === 'string' ? JSON.parse(init.body) : undefined;
        this.calls.push({ method, path, body });

        const key = `${method} ${path}`;
        const override = this.overrides.get(key);
        if (override) {
          this.overrides.delete(key);
          const reply = await override();
          return toResponse(reply);
        }

        return toResponse(this.handle(method, path, url.searchParams, body));
      }),
    );
  }

  private handle(
    method: string,
    path: string,
    params: URLSearchParams,
    body: unknown,
  ): FakeReply {
    if (method === 'GET' && path === FEATURES_URL) return SCHEDULES_ON;
    if (method === 'GET' && path === LIST_URL) {
      const status = params.get('status');
      const items: ScheduleListItem[] =
        this.current && (!status || this.current.status === status)
          ? [{ ...this.current, workflowName: WORKFLOW_NAME }]
          : [];
      return { status: 200, body: { items, page: 0, size: 20, total: items.length } };
    }
    if (method === 'GET' && path === SCHEDULE_URL) {
      return this.current ? { status: 200, body: this.current } : NO_SCHEDULE;
    }
    if (method === 'PUT' && path === SCHEDULE_URL) {
      const req = body as SetScheduleRequest;
      const active = req.active !== false;
      const nextTime = req.time ?? '08:00';
      this.current = schedule({
        frequency: req.frequency,
        dayOfWeek: req.dayOfWeek ?? null,
        dayOfMonth: req.dayOfMonth ?? null,
        time: nextTime,
        timezone: req.timezone ?? 'Asia/Ho_Chi_Minh',
        input: req.input ?? null,
        acknowledgeCost: Boolean(req.acknowledgeCost),
        status: active ? 'active' : 'paused',
        pausedAt: active ? null : '2026-11-02T00:00:00Z',
        nextRunAt: active ? '2026-11-17T02:00:00Z' : null,
        nextRunLocal: active ? `2026-11-17T${nextTime}:00+07:00` : null,
        updatedAt: `2026-11-01T00:00:${String(this.calls.length).padStart(2, '0')}Z`,
      });
      return { status: 200, body: this.current };
    }
    if (method === 'POST' && path === `${SCHEDULE_URL}/pause`) {
      if (!this.current) return NO_SCHEDULE;
      this.current = {
        ...this.current,
        status: 'paused',
        pausedAt: '2026-11-02T00:00:00Z',
        nextRunAt: null,
        nextRunLocal: null,
        updatedAt: `2026-11-02T00:00:${String(this.calls.length).padStart(2, '0')}Z`,
      };
      return { status: 200, body: this.current };
    }
    if (method === 'POST' && path === `${SCHEDULE_URL}/resume`) {
      if (!this.current) return NO_SCHEDULE;
      const time = this.current.time;
      this.current = {
        ...this.current,
        status: 'active',
        pausedAt: null,
        pauseReason: null,
        nextRunAt: '2026-11-17T02:00:00Z',
        nextRunLocal: `2026-11-17T${time}:00+07:00`,
        updatedAt: `2026-11-03T00:00:${String(this.calls.length).padStart(2, '0')}Z`,
      };
      return { status: 200, body: this.current };
    }
    if (method === 'POST' && path === `${SCHEDULE_URL}/run-now`) {
      if (!this.current) return NO_SCHEDULE;
      this.runCounter += 1;
      const runId = `run-${this.runCounter}`;
      this.fires = [
        fire(this.runCounter, { id: `f-${runId}`, trigger: 'manual', runId }),
        ...this.fires,
      ];
      return { status: 201, body: { id: runId, workflowId: 'w1' } };
    }
    if (method === 'GET' && path === FIRES_URL) {
      return firesPage(this.fires);
    }
    return { status: 404, body: { status: 404, detail: 'Not found' } };
  }
}

function toResponse(reply: FakeReply): Response {
  return new Response(reply.body === undefined ? null : JSON.stringify(reply.body), {
    status: reply.status,
  });
}

function RunPageStub() {
  const { runId } = useParams();
  return <p>Run page: {runId}</p>;
}

function renderFlow(initialPath = '/runs/schedules') {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  const result = render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[initialPath]}>
        <nav aria-label="Test navigation">
          <Link to="/runs/schedules">All schedules</Link>
          <Link to="/workflows/w1">Workflow panel</Link>
        </nav>
        <Routes>
          <Route path="/runs/schedules" element={<SchedulesPage />} />
          <Route
            path="/workflows/w1"
            element={<SchedulePanel workflow={WORKFLOW} adVideo={false} />}
          />
          <Route path="/workflows/:id/runs/:runId" element={<RunPageStub />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
  return { ...result, queryClient };
}

describe('Schedule cross-view flow', () => {
  let restoreDialog: () => void;

  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });

  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  it('connects SchedulePanel and SchedulesPage across loading, empty, create, pause, resume, focus, and run-now', async () => {
    const store = new ScheduleStore();
    const initialList = deferred<FakeReply>();
    store.once(`GET ${LIST_URL}`, () => initialList.promise);
    store.stub();

    const { container } = renderFlow('/runs/schedules');
    const user = userEvent.setup();

    expect(container.querySelector('[aria-busy="true"]')).toHaveTextContent('Loading your schedules');
    expect(screen.queryByRole('list')).not.toBeInTheDocument();

    initialList.resolve({ status: 200, body: { items: [], page: 0, size: 20, total: 0 } });
    expect(
      await screen.findByText('You have no schedules yet. Open a workflow to set one.'),
    ).toBeInTheDocument();

    await user.click(screen.getByRole('link', { name: 'Workflow panel' }));
    expect(await screen.findByText('No schedule yet.')).toBeInTheDocument();

    await user.selectOptions(screen.getByLabelText('Time'), '09:00');
    await user.type(screen.getByLabelText('Input for each run (optional)'), 'Morning brief');
    await user.click(
      screen.getByLabelText(
        'I accept that each scheduled run costs credits, even when my balance runs low',
      ),
    );
    await user.click(screen.getByRole('button', { name: 'Save schedule' }));

    expect(await screen.findByText('Daily at 09:00')).toBeInTheDocument();
    expect(screen.getByText('Next run: 2026-11-17 09:00 (Asia/Ho_Chi_Minh)')).toBeInTheDocument();
    expect(store.calls.find((call) => call.method === 'PUT')?.body).toMatchObject({
      frequency: 'daily',
      time: '09:00',
      input: 'Morning brief',
      acknowledgeCost: true,
      active: true,
    });

    await user.click(screen.getByRole('link', { name: 'All schedules' }));
    const activeRow = (await screen.findByRole('link', { name: `Open ${WORKFLOW_NAME}` })).closest(
      'li',
    )!;
    expect(within(activeRow).getByText('Active')).toBeInTheDocument();
    expect(within(activeRow).getByText('Daily at 09:00')).toBeInTheDocument();
    expect(
      within(activeRow).getByText('Next run: 2026-11-17 09:00 (Asia/Ho_Chi_Minh)'),
    ).toBeInTheDocument();

    const pendingPause = deferred<FakeReply>();
    store.once(`POST ${SCHEDULE_URL}/pause`, () => pendingPause.promise);
    await user.click(within(activeRow).getByRole('button', { name: 'Pause' }));

    const pauseOnList = within(activeRow).getByRole('button', { name: 'Pause' });
    expect(pauseOnList).toBeDisabled();
    expect(pauseOnList).toHaveAttribute('aria-busy', 'true');

    store.current = {
      ...store.current!,
      status: 'paused',
      pausedAt: '2026-11-02T00:00:00Z',
      nextRunAt: null,
      nextRunLocal: null,
    };
    pendingPause.resolve({ status: 200, body: store.current });
    expect(await within(activeRow).findByRole('button', { name: 'Resume' })).toBeInTheDocument();
    expect(within(activeRow).getAllByText('Paused').length).toBeGreaterThanOrEqual(1);

    await user.click(within(activeRow).getByRole('link', { name: `Open ${WORKFLOW_NAME}` }));
    expect(await screen.findByText('No next run while paused.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Resume' })).toBeInTheDocument();

    const pendingResume = deferred<FakeReply>();
    store.once(`POST ${SCHEDULE_URL}/resume`, () => pendingResume.promise);
    await user.click(screen.getByRole('button', { name: 'Resume' }));

    const resumeOnPanel = screen.getByRole('button', { name: 'Resume' });
    expect(resumeOnPanel).toBeDisabled();
    expect(resumeOnPanel).toHaveAttribute('aria-busy', 'true');

    store.current = {
      ...store.current!,
      status: 'active',
      pausedAt: null,
      nextRunAt: '2026-11-17T02:00:00Z',
      nextRunLocal: '2026-11-17T09:00:00+07:00',
    };
    pendingResume.resolve({ status: 200, body: store.current });
    expect(await screen.findByRole('button', { name: 'Pause' })).toBeInTheDocument();
    expect(screen.getByText('Next run: 2026-11-17 09:00 (Asia/Ho_Chi_Minh)')).toBeInTheDocument();

    await user.click(screen.getByRole('link', { name: 'All schedules' }));
    const resumedRow = (await screen.findByRole('link', { name: `Open ${WORKFLOW_NAME}` })).closest(
      'li',
    )!;
    expect(within(resumedRow).getByText('Active')).toBeInTheDocument();
    expect(within(resumedRow).getByRole('button', { name: 'Pause' })).toBeInTheDocument();

    await user.click(within(resumedRow).getByRole('link', { name: `Open ${WORKFLOW_NAME}` }));
    await user.click(await screen.findByRole('button', { name: 'Pause' }));
    expect(await screen.findByRole('button', { name: 'Resume' })).toBeInTheDocument();

    await user.click(screen.getByRole('link', { name: 'All schedules' }));
    const pausedRow = (await screen.findByRole('link', { name: `Open ${WORKFLOW_NAME}` })).closest(
      'li',
    )!;
    expect(within(pausedRow).getByRole('button', { name: 'Resume' })).toBeInTheDocument();
    await user.click(within(pausedRow).getByRole('button', { name: 'Resume' }));
    expect(await within(pausedRow).findByRole('button', { name: 'Pause' })).toBeInTheDocument();

    await user.click(within(pausedRow).getByRole('link', { name: `Open ${WORKFLOW_NAME}` }));
    const deleteButton = await screen.findByRole('button', { name: 'Delete' });
    await user.click(deleteButton);
    expect(await screen.findByRole('dialog', { name: 'Delete this schedule?' })).toBeInTheDocument();
    await user.keyboard('{Escape}');
    await waitFor(() => expect(deleteButton).toHaveFocus());

    const pendingRunNow = deferred<FakeReply>();
    store.once(`POST ${SCHEDULE_URL}/run-now`, () => pendingRunNow.promise);
    await user.click(screen.getByRole('button', { name: 'Run now' }));

    const runNowButton = screen.getByRole('button', { name: 'Run now' });
    expect(runNowButton).toBeDisabled();
    expect(runNowButton).toHaveAttribute('aria-busy', 'true');
    expect(screen.getByRole('button', { name: 'Pause' })).toBeDisabled();

    pendingRunNow.resolve({ status: 201, body: { id: 'run-1', workflowId: 'w1' } });
    expect(await screen.findByText('Run page: run-1')).toBeInTheDocument();
  });

  it('recovers cleanly from list, toggle, and run-now API errors across both views', async () => {
    const store = new ScheduleStore(schedule({ time: '09:00', nextRunLocal: '2026-11-17T09:00:00+07:00' }));
    store.once(`GET ${LIST_URL}`, () => ({ status: 500, body: { status: 500, detail: 'down' } }));
    store.stub();

    renderFlow('/runs/schedules');
    const user = userEvent.setup();

    expect(await screen.findByText('Something went wrong. Try again.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    const row = (await screen.findByRole('link', { name: `Open ${WORKFLOW_NAME}` })).closest('li')!;
    expect(within(row).getByText('Active')).toBeInTheDocument();

    store.once(`POST ${SCHEDULE_URL}/pause`, () => ({
      status: 500,
      body: { status: 500, detail: 'transient error' },
    }));
    await user.click(within(row).getByRole('button', { name: 'Pause' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong. Try again.');
    expect(within(row).getByText('Active')).toBeInTheDocument();

    await user.click(within(row).getByRole('button', { name: 'Pause' }));
    expect(await within(row).findByRole('button', { name: 'Resume' })).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();

    await user.click(within(row).getByRole('link', { name: `Open ${WORKFLOW_NAME}` }));
    expect(await screen.findByRole('button', { name: 'Resume' })).toBeInTheDocument();
    store.once(`POST ${SCHEDULE_URL}/run-now`, () => ({
      status: 503,
      body: { status: 503, detail: 'busy' },
    }));
    await user.click(screen.getByRole('button', { name: 'Run now' }));
    expect(
      await screen.findByText('Running is unavailable right now. Try again later.'),
    ).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('Run page: run-1')).toBeInTheDocument();
  });
});
