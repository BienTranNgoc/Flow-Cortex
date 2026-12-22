import type {
  ScheduleFireResponse,
  ScheduleListItem,
  ScheduleResponse,
} from '@flow-cortex/api-client';

export const SCHEDULE_URL = '/api/v1/workflows/w1/schedule';
export const FIRES_URL = '/api/v1/workflows/w1/schedule/runs';
export const FEATURES_URL = '/api/v1/features';
export const SCHEDULES_ON = { status: 200, body: { schedules: true } };

export function schedule(overrides: Partial<ScheduleResponse> = {}): ScheduleResponse {
  return {
    id: 's1',
    workflowId: 'w1',
    frequency: 'daily',
    dayOfWeek: null,
    dayOfMonth: null,
    time: '08:00',
    timezone: 'Asia/Ho_Chi_Minh',
    status: 'active',
    pausedAt: null,
    nextRunAt: '2026-11-17T01:00:00Z',
    nextRunLocal: '2026-11-17T08:00:00+07:00',
    input: null,
    acknowledgeCost: false,
    createdAt: '2026-11-01T00:00:00Z',
    updatedAt: '2026-11-01T00:00:00Z',
    ...overrides,
  };
}

export function paused(): ScheduleResponse {
  return schedule({ status: 'paused', nextRunAt: null, nextRunLocal: null, pausedAt: '2026-11-02T00:00:00Z' });
}

export function pausedByTheSystem(reason: ScheduleResponse['pauseReason'] = 'textInputOnly'): ScheduleResponse {
  return { ...paused(), pauseReason: reason };
}

export function fire(n: number, overrides: Partial<ScheduleFireResponse> = {}): ScheduleFireResponse {
  return {
    id: `f${n}`,
    trigger: 'scheduled',
    scheduledAt: '2026-11-16T01:00:00Z',
    status: 'started',
    runId: `r${n}`,
    runStatus: 'completed',
    errorCode: null,
    errorMessage: null,
    createdAt: '2026-11-16T01:00:00Z',
    ...overrides,
  };
}

export function firesPage(items: ScheduleFireResponse[], total = items.length) {
  return { status: 200, body: { items, page: 0, size: 20, total } };
}

export function listItem(n: number, overrides: Partial<ScheduleListItem> = {}): ScheduleListItem {
  return {
    ...schedule({ id: `s${n}`, workflowId: `w${n}` }),
    workflowName: `Workflow ${n}`,
    ...overrides,
  };
}

/** Request URLs (path and query) of every `fetch` since `stubApi`, in order. */
export function requestedUrls(): string[] {
  return vi.mocked(fetch).mock.calls.map((call) => String(call[0]));
}
