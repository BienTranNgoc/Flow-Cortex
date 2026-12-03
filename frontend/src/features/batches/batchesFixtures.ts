import type { BatchResponse, BatchRowResponse } from '@flow-cortex/api-client';

export const LIST_URL = '/api/v1/batches';
export const ONE_URL = '/api/v1/batches/b1';
export const ROWS_URL = '/api/v1/batches/b1/rows';
export const CREATE_URL = '/api/v1/workflows/w1/batches';

export function batch(overrides: Partial<BatchResponse> = {}): BatchResponse {
  return {
    id: 'b1',
    workflowId: 'w1',
    workflowName: 'Echo',
    name: 'November leads',
    status: 'running',
    concurrency: 2,
    totalRows: 10,
    pendingRows: 4,
    runningRows: 2,
    completedRows: 3,
    failedRows: 1,
    cancelledRows: 0,
    createdAt: '2026-11-16T01:00:00Z',
    ...overrides,
  };
}

export function row(n: number, overrides: Partial<BatchRowResponse> = {}): BatchRowResponse {
  return {
    rowIndex: n,
    input: `input ${n}`,
    status: 'completed',
    runId: `r${n}`,
    ...overrides,
  };
}

export function pageOf<T>(items: T[], total = items.length, page = 0, size = 20) {
  return { status: 200, body: { items, page, size, total } };
}

/** Request URLs (path and query) of every `fetch` since `stubApi`, in order. */
export function requestedUrls(): string[] {
  return vi.mocked(fetch).mock.calls.map((call) => String(call[0]));
}

export function callsTo(path: string): number {
  return requestedUrls().filter((url) => url.split('?')[0] === path).length;
}
