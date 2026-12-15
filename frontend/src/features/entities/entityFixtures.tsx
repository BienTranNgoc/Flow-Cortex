/* eslint-disable react-refresh/only-export-components -- test helpers, never hot-reloaded */
import type {
  EntityListResponse,
  EntityPartResponse,
  EntityResponse,
  EntityRestoreResponse,
  EntityRunResponse,
  EntityVersionDetailResponse,
  EntityVersionResponse,
  PageViewEntityRunResponse,
  PageViewEntityVersionResponse,
} from '@flow-cortex/api-client';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render } from '@testing-library/react';
import type { ReactElement, ReactNode } from 'react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import type { FakeReply } from '../../test/fakeApi';

export interface EntityCall {
  readonly method: string;
  readonly url: URL;
  readonly body: unknown;
}

type Handler = (call: EntityCall) => FakeReply | Promise<FakeReply>;

export function entityPart(n: number, over: Partial<EntityPartResponse> = {}): EntityPartResponse {
  return {
    id: `p${n}`,
    role: 'logo',
    label: `Part ${n}`,
    sort: n - 1,
    asset: {
      id: `asset-${n}`,
      kind: 'image',
      title: `Image ${n}.png`,
      mimeType: 'image/png',
    },
    ...over,
  };
}

export function entityItem(n: number, over: Partial<EntityResponse> = {}): EntityResponse {
  return {
    id: `e${n}`,
    kind: 'brand',
    handle: `brand-${n}`,
    name: `Brand ${n}`,
    fields: {
      voice: 'Warm and direct',
      colors: ['#112233'],
    },
    categoryLabel: 'Cosmetics',
    tags: ['launch'],
    parts: [entityPart(1)],
    version: 1,
    createdAt: '2026-12-01T10:00:00Z',
    updatedAt: '2026-12-02T10:00:00Z',
    ...over,
  };
}

export function entityListBody(
  items: EntityResponse[],
  over: Partial<EntityListResponse> = {},
): EntityListResponse {
  return {
    items,
    page: 0,
    size: 20,
    total: items.length,
    counts: {
      brand: items.filter((item) => item.kind === 'brand').length,
      product: items.filter((item) => item.kind === 'product').length,
      character: items.filter((item) => item.kind === 'character').length,
      voice: items.filter((item) => item.kind === 'voice').length,
    },
    ...over,
  };
}

export function entityVersion(
  version: number,
  over: Partial<EntityVersionResponse> = {},
): EntityVersionResponse {
  return {
    version,
    createdAt: '2026-12-01T10:00:00Z',
    current: version === 1,
    changes: [{ code: 'created' }],
    usedInRuns: 0,
    ...over,
  };
}

export function entityVersionsBody(
  items: EntityVersionResponse[],
  over: Partial<PageViewEntityVersionResponse> = {},
): PageViewEntityVersionResponse {
  return {
    items,
    page: 0,
    size: 20,
    total: items.length,
    ...over,
  };
}

export function entityVersionDetailBody(
  entity: EntityResponse,
  over: Partial<EntityVersionDetailResponse> = {},
): EntityVersionDetailResponse {
  return {
    version: entity.version,
    createdAt: entity.updatedAt,
    current: true,
    entity,
    ...over,
  };
}

export function entityRestoreBody(
  entity: EntityResponse,
  over: Partial<EntityRestoreResponse> = {},
): EntityRestoreResponse {
  return {
    ...entity,
    droppedParts: [],
    ...over,
  };
}

export function entityRun(n: number, over: Partial<EntityRunResponse> = {}): EntityRunResponse {
  return {
    runId: `run-${n}`,
    workflowId: `wf-${n}`,
    workflowName: `Workflow ${n}`,
    version: 1,
    completedAt: '2026-12-03T10:00:00Z',
    ...over,
  };
}

export function entityRunsBody(
  items: EntityRunResponse[],
  over: Partial<PageViewEntityRunResponse> = {},
): PageViewEntityRunResponse {
  return {
    items,
    page: 0,
    size: 20,
    total: items.length,
    ...over,
  };
}

export const ok = (body: unknown, status = 200): FakeReply => ({ status, body });
export const noContent = (): FakeReply => ({ status: 204 });
export const failure = (status: number, extra: Record<string, unknown> = {}): FakeReply => ({
  status,
  body: { status, detail: 'problem', ...extra },
});

export function stubEntityApi(routes: Record<string, Handler | FakeReply> = {}): EntityCall[] {
  const calls: EntityCall[] = [];
  const table: Record<string, Handler | FakeReply> = {
    'GET /api/v1/entities/tags': ok({ items: [{ tag: 'launch', count: 2 }] }),
    'GET /api/v1/entities/categories': ok({ items: [{ label: 'Cosmetics', count: 1 }] }),
    'GET /api/v1/entities/labels': ok({ items: [{ label: 'Primary', count: 1 }] }),
    ...routes,
  };
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: string, init?: RequestInit) => {
      const url = new URL(input, 'http://localhost');
      const method = init?.method ?? 'GET';
      const call: EntityCall = {
        method,
        url,
        body: typeof init?.body === 'string' ? JSON.parse(init.body) : undefined,
      };
      calls.push(call);
      const handler = table[`${method} ${url.pathname}`];
      const reply =
        typeof handler === 'function'
          ? await handler(call)
          : (handler ?? { status: 404, body: { status: 404, detail: 'Not found' } });
      return new Response(reply.body === undefined ? null : JSON.stringify(reply.body), {
        status: reply.status,
      });
    }),
  );
  return calls;
}

export function callsTo(calls: EntityCall[], method: string, path: string): EntityCall[] {
  return calls.filter((call) => call.method === method && call.url.pathname === path);
}

export function newClient(): QueryClient {
  return new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
}

export function hookWrapper(url = '/entities', client = newClient()) {
  return function Wrapper({ children }: Readonly<{ children: ReactNode }>) {
    return (
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={[url]}>{children}</MemoryRouter>
      </QueryClientProvider>
    );
  };
}

export function renderAt(url: string, page: ReactElement, path = '/entities', extra?: ReactElement) {
  const client = newClient();
  const result = render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[url]}>
        <Routes>
          <Route path={path} element={page} />
          {extra}
        </Routes>
        <LocationReadout />
      </MemoryRouter>
    </QueryClientProvider>,
  );
  return { ...result, client };
}

function LocationReadout() {
  const location = useLocation();
  return <span data-testid="location">{`${location.pathname}${location.search}`}</span>;
}
