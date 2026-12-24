import { setToken } from '@flow-cortex/api-client';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { renderHook, waitFor } from '@testing-library/react';
import { createElement, type ReactNode } from 'react';
import {
  AD_VIDEO_FILM_WORKFLOW_ID,
  AD_VIDEO_MC_WORKFLOW_ID,
} from '../workflow/ad-video/adVideoSchemas';
import {
  useMarketplaceBrowse,
  useRecommended,
  useSavedWorkflows,
  useSimilar,
} from './useMarketplace';

const AD_VIDEO_ID = '9aa35334-b672-4b6c-93e8-1a4c2cc14301';

const item = (id: string) => ({
  workflow: { id, name: `Workflow ${id}` },
  bookmarked: false,
});

function createWrapper() {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return ({ children }: { children: ReactNode }) =>
    createElement(QueryClientProvider, { client: queryClient }, children);
}

function stubFetchWithUrls(
  routes: Record<string, { status: number; body: unknown }>,
): Array<{ method: string; url: string }> {
  const calls: Array<{ method: string; url: string }> = [];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: string, init?: RequestInit) => {
      const method = init?.method ?? 'GET';
      calls.push({ method, url: input });
      const path = input.split('?')[0] ?? input;
      const reply = routes[`${method} ${path}`] ?? {
        status: 404,
        body: { status: 404, detail: 'Not found' },
      };
      return new Response(JSON.stringify(reply.body), { status: reply.status });
    }),
  );
  return calls;
}

describe('useMarketplace capability-aware filtering', () => {
  beforeEach(() => setToken('member', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('hides adVideoWorkflowId across browse, recommended, similar and saved lists when adVideoEnabled is false', async () => {
    const rawItems = [
      item(AD_VIDEO_ID),
      item(AD_VIDEO_MC_WORKFLOW_ID),
      item(AD_VIDEO_FILM_WORKFLOW_ID),
      item('w1'),
      item('w2'),
    ];
    stubFetchWithUrls({
      'GET /api/v1/capabilities': {
        status: 200,
        body: {
          mediaEnabled: true,
          adVideoEnabled: false,
          adVideoWorkflowId: AD_VIDEO_ID,
        },
      },
      'GET /api/v1/marketplace/workflows': {
        status: 200,
        body: { data: rawItems, meta: { page: 0, size: 20, total: 5 } },
      },
      'GET /api/v1/marketplace/recommended': {
        status: 200,
        body: { data: rawItems },
      },
      'GET /api/v1/marketplace/workflows/w1/similar': {
        status: 200,
        body: { data: rawItems },
      },
      'GET /api/v1/workflows/bookmarked': {
        status: 200,
        body: { data: rawItems, meta: { page: 0, size: 20, total: 5 } },
      },
    });

    const wrapper = createWrapper();
    const { result } = renderHook(
      () => ({
        browse: useMarketplaceBrowse({ q: '', types: [], sort: 'trending' }),
        recommended: useRecommended(4),
        similar: useSimilar('w1', 4),
        saved: useSavedWorkflows(),
      }),
      { wrapper },
    );

    await waitFor(() => {
      expect(result.current.browse.data?.items.map((x) => x.workflow.id)).toEqual(['w1', 'w2']);
      expect(result.current.browse.data?.total).toBe(2);
      expect(result.current.recommended.data?.map((x) => x.workflow.id)).toEqual(['w1', 'w2']);
      expect(result.current.similar.data?.map((x) => x.workflow.id)).toEqual(['w1', 'w2']);
      expect(result.current.saved.data?.items.map((x) => x.workflow.id)).toEqual(['w1', 'w2']);
      expect(result.current.saved.data?.total).toBe(2);
    });
  });

  it('requests extra items and slices back to limit so useRecommended(4) keeps 4 visible cards when MC is included', async () => {
    const calls = stubFetchWithUrls({
      'GET /api/v1/capabilities': {
        status: 200,
        body: {
          mediaEnabled: true,
          adVideoEnabled: true,
          adVideoWorkflowId: AD_VIDEO_ID,
        },
      },
      'GET /api/v1/marketplace/recommended': {
        status: 200,
        body: {
          data: [
            item('w1'),
            item(AD_VIDEO_MC_WORKFLOW_ID),
            item('w2'),
            item('w3'),
            item('w4'),
            item('w5'),
          ],
        },
      },
    });

    const wrapper = createWrapper();
    const { result } = renderHook(() => useRecommended(4), { wrapper });

    await waitFor(() => expect(result.current.isSuccess).toBe(true));
    expect(result.current.data?.map((x) => x.workflow.id)).toEqual(['w1', 'w2', 'w3', 'w4']);
    const recCall = calls.find((c) => c.url.includes('/api/v1/marketplace/recommended'));
    expect(recCall?.url).toContain('limit=7');
  });

  it('requests extra items and slices back to limit for useSimilar when MC is included', async () => {
    const calls = stubFetchWithUrls({
      'GET /api/v1/capabilities': {
        status: 200,
        body: {
          mediaEnabled: true,
          adVideoEnabled: true,
          adVideoWorkflowId: AD_VIDEO_ID,
        },
      },
      'GET /api/v1/marketplace/workflows/w1/similar': {
        status: 200,
        body: {
          data: [
            item(AD_VIDEO_MC_WORKFLOW_ID),
            item('w2'),
            item('w3'),
            item('w4'),
            item('w5'),
            item('w6'),
          ],
        },
      },
    });

    const wrapper = createWrapper();
    const { result } = renderHook(() => useSimilar('w1', 4), { wrapper });

    await waitFor(() => expect(result.current.isSuccess).toBe(true));
    expect(result.current.data?.map((x) => x.workflow.id)).toEqual(['w2', 'w3', 'w4', 'w5']);
    const simCall = calls.find((c) => c.url.includes('/api/v1/marketplace/workflows/w1/similar'));
    expect(simCall?.url).toContain('limit=7');
  });
});
