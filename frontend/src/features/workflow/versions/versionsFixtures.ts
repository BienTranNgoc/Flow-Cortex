import type { WorkflowResponse, WorkflowVersionResponse } from '@flow-cortex/api-client';

/** One version row; `n` doubles as the row id so lists are easy to read in a test. */
export function version(
  n: number,
  overrides: Partial<WorkflowVersionResponse> = {},
): WorkflowVersionResponse {
  return {
    id: `v-${n}`,
    version: n,
    changelog: `Change ${n}`,
    source: 'manual',
    publishedAt: '2026-01-02T03:04:05Z',
    releasedAt: '2026-01-02T03:04:05Z',
    published: false,
    ...overrides,
  };
}

export function workflow(
  owned: boolean,
  overrides: Partial<WorkflowResponse> = {},
): WorkflowResponse {
  return {
    id: 'w1',
    name: 'Echo',
    visibility: 'public',
    available: true,
    allowFork: true,
    forkCount: 0,
    generateInsight: false,
    bookmarked: false,
    owned,
    startInput: 'text',
    inputFields: [],
    steps: [],
    ...overrides,
  };
}

/** Full request URLs (with the query string) of every `fetch` since `stubApi`, in order. */
export function requestedUrls(): string[] {
  return vi.mocked(fetch).mock.calls.map((call) => String(call[0]));
}

export const VERSIONS = '/api/v1/workflows/w1/versions';
