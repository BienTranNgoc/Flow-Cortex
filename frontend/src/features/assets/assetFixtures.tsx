/* eslint-disable react-refresh/only-export-components -- test helpers, never hot-reloaded */
import type {
  AssetGroupPageResponse,
  AssetItemResponse,
  AssetPageResponse,
  AssetUsageResponse,
} from '@flow-cortex/api-client';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render } from '@testing-library/react';
import type { ReactElement, ReactNode } from 'react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import type { FakeReply } from '../../test/fakeApi';

export interface AssetCall {
  readonly method: string;
  readonly url: URL;
  readonly body: unknown;
}

type Handler = (call: AssetCall) => FakeReply | Promise<FakeReply>;

export function assetItem(n: number, over: Partial<AssetItemResponse> = {}): AssetItemResponse {
  return {
    id: `a${n}`,
    kind: 'image',
    title: `Asset ${n}`,
    source: 'run',
    mimeType: 'image/png',
    bytes: 1024 * n,
    createdAt: '2026-12-01T10:00:00Z',
    runId: `r${n}`,
    workflowId: 'w1',
    workflowName: 'Promo',
    favorite: false,
    tags: [],
    missing: false,
    ...over,
  };
}

/** A document uploaded straight into the library: it has no run and no workflow. */
export function uploadedDocument(n: number): AssetItemResponse {
  const item = assetItem(n, {
    kind: 'document',
    source: 'library',
    mimeType: 'application/pdf',
  });
  delete item.runId;
  delete item.workflowId;
  delete item.workflowName;
  return item;
}

export function listBody(
  items: AssetItemResponse[],
  meta: Partial<AssetPageResponse['meta']> = {},
): AssetPageResponse {
  return {
    items,
    meta: {
      total: items.length,
      counts: {
        all: items.length,
        video: 1,
        image: items.length,
        audio: 0,
        document: 0,
        favorite: 2,
      },
      mark: 'M1',
      ...meta,
    },
  };
}

export function groupsBody(
  groups: AssetGroupPageResponse['groups'],
  totalGroups = groups.length,
): AssetGroupPageResponse {
  return { groups, meta: { totalGroups, mark: 'G1' } };
}

export const USAGE: AssetUsageResponse = {
  total: { count: 3, bytes: 3 * 1024 * 1024 },
  byKind: {
    video: { count: 1, bytes: 2 * 1024 * 1024 },
    image: { count: 2, bytes: 1024 * 1024 },
    audio: { count: 0, bytes: 0 },
    document: { count: 0, bytes: 0 },
  },
  uploads: { usedBytes: 0, maxBytes: 5 * 1024 * 1024 * 1024 },
};

export const ok = (body: unknown): FakeReply => ({ status: 200, body });
export const failure = (status: number, extra: Record<string, unknown> = {}): FakeReply => ({
  status,
  body: { status, detail: 'problem', ...extra },
});

/**
 * Replaces `fetch` with a router keyed `"METHOD /path"` whose handlers see the full URL and the
 * parsed body. Usage and tags have defaults; everything unmatched answers 404.
 */
export function stubAssetApi(routes: Record<string, Handler | FakeReply> = {}): AssetCall[] {
  const calls: AssetCall[] = [];
  const table: Record<string, Handler | FakeReply> = {
    'GET /api/v1/assets/usage': ok(USAGE),
    'GET /api/v1/assets/tags': ok({ tags: [{ label: 'promo', count: 2 }] }),
    ...routes,
  };
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: string, init?: RequestInit) => {
      const url = new URL(input, 'http://localhost');
      const method = init?.method ?? 'GET';
      const call: AssetCall = {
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

export function callsTo(calls: AssetCall[], method: string, path: string): AssetCall[] {
  return calls.filter((call) => call.method === method && call.url.pathname === path);
}

export function newClient(): QueryClient {
  return new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
}

/** Wrapper for `renderHook`: a fresh query client and a router at `url`. */
export function hookWrapper(url = '/assets', client = newClient()) {
  return function Wrapper({ children }: Readonly<{ children: ReactNode }>) {
    return (
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={[url]}>{children}</MemoryRouter>
      </QueryClientProvider>
    );
  };
}

/** Renders the library and detail routes with a location readout, starting at `url`. */
export function renderAt(url: string, page: ReactElement, path = '/assets', extra?: ReactElement) {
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
  return <output data-testid="location">{`${location.pathname}${location.search}`}</output>;
}
