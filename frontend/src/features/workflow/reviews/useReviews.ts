import { useEffect, useRef } from 'react';
import {
  useInfiniteQuery,
  useMutation,
  useQuery,
  useQueryClient,
  type InfiniteData,
} from '@tanstack/react-query';
import {
  ApiError,
  authHeaders,
  deleteMyWorkflowReview,
  getMyWorkflowReport,
  getMyWorkflowReview,
  getWorkflowReviewSummary,
  listWorkflowReviews,
  putMyWorkflowReview,
  reportWorkflow,
  reportWorkflowReview,
  setWorkflowReviewHelpful,
  unwrap,
} from '@flow-cortex/api-client';
import type {
  ListWorkflowReviewsSort,
  ReportRequest,
  ReportWorkflowRequest,
  ReviewListItemResponse,
  ReviewPageResponse,
  ReviewRequest,
  ReviewResponse,
} from '@flow-cortex/api-client';
import { untilLinkRenewal } from '../../../lib/signedLinks';

const PAGE_SIZE = 10;

const reviewsKey = (id: string) => ['workflows', id, 'reviews'] as const;
const listKey = (id: string) => [...reviewsKey(id), 'list'] as const;
const reportKey = (id: string) => ['workflows', id, 'my-report'] as const;

export interface ReviewFilters {
  readonly sort: ListWorkflowReviewsSort;
  /** Only reviews with this many stars, or all of them. */
  readonly rating: number | null;
  readonly withComment?: boolean;
  readonly withImages?: boolean;
}

/** Offset pages can repeat a review when a new one arrives between reads; the first one stays. */
function merged(pages: readonly ReviewPageResponse[]): ReviewListItemResponse[] {
  const byId = new Map<string, ReviewListItemResponse>();
  for (const review of pages.flatMap((page) => page.data)) {
    if (!byId.has(review.id)) byId.set(review.id, review);
  }
  return [...byId.values()];
}

/** How long the signed image links of the loaded reviews stay good; false when there is no image. */
function renewal(reviews: readonly { images: readonly { expiresAt: string }[] }[]): number | false {
  return (
    untilLinkRenewal(reviews.flatMap((review) => review.images.map((image) => image.expiresAt))) ||
    false
  );
}

export function useReviewList(workflowId: string, filters: ReviewFilters, enabled = true) {
  return useInfiniteQuery({
    queryKey: [...listKey(workflowId), filters],
    queryFn: ({ pageParam }) =>
      unwrap(
        listWorkflowReviews(
          workflowId,
          {
            sort: filters.sort,
            page: pageParam,
            size: PAGE_SIZE,
            ...(filters.rating === null ? {} : { rating: filters.rating }),
            ...(filters.withComment ? { withComment: true } : {}),
            ...(filters.withImages ? { withImages: true } : {}),
          },
          authHeaders(),
        ),
      ),
    initialPageParam: 0,
    getNextPageParam: ({ meta }) =>
      (meta.page + 1) * meta.size < meta.total ? meta.page + 1 : undefined,
    refetchInterval: (query) => renewal((query.state.data?.pages ?? []).flatMap((p) => p.data)),
    select: (data) => ({ items: merged(data.pages), total: data.pages[0]?.meta.total ?? 0 }),
    enabled,
  });
}

export function useReviewSummary(workflowId: string, enabled = true) {
  return useQuery({
    queryKey: [...reviewsKey(workflowId), 'summary'],
    queryFn: () => unwrap(getWorkflowReviewSummary(workflowId, authHeaders())),
    enabled,
  });
}

/** Refreshes cached review summary (including canReview) once a run finishes. */
export function useRefreshReviewsOnCompletion(
  workflowId: string | undefined,
  status: string | undefined,
) {
  const queryClient = useQueryClient();
  const refreshed = useRef(false);
  useEffect(() => {
    if (!workflowId || status !== 'completed' || refreshed.current) return;
    refreshed.current = true;
    void queryClient.invalidateQueries({ queryKey: reviewsKey(workflowId) });
  }, [workflowId, status, queryClient]);
}

/** The member's own review, or null when they have not written one. */
export function useMyReview(workflowId: string, enabled: boolean) {
  return useQuery({
    queryKey: [...reviewsKey(workflowId), 'mine'],
    queryFn: async (): Promise<ReviewResponse | null> => {
      try {
        return await unwrap(getMyWorkflowReview(workflowId, authHeaders()));
      } catch (error) {
        if (error instanceof ApiError && error.status === 404) return null;
        throw error;
      }
    },
    refetchInterval: (query) => (query.state.data ? renewal([query.state.data]) : false),
    enabled,
  });
}

/** The average also shows on every marketplace card, so those lists reload with the reviews. */
function useReloadReviews(workflowId: string) {
  const queryClient = useQueryClient();
  return () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: reviewsKey(workflowId) }),
      queryClient.invalidateQueries({ queryKey: ['marketplace'] }),
    ]);
}

export function useSaveReview(workflowId: string) {
  const reload = useReloadReviews(workflowId);
  return useMutation({
    mutationFn: (body: ReviewRequest) =>
      unwrap(putMyWorkflowReview(workflowId, body, authHeaders())),
    onSuccess: reload,
  });
}

export function useDeleteReview(workflowId: string) {
  const reload = useReloadReviews(workflowId);
  return useMutation({
    mutationFn: () => unwrap(deleteMyWorkflowReview(workflowId, authHeaders())),
    onSuccess: reload,
  });
}

/** Marks a review helpful or takes the mark back; the row takes the answer without moving in the list. */
export function useHelpful(workflowId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ reviewId, helpful }: { reviewId: string; helpful: boolean }) =>
      unwrap(setWorkflowReviewHelpful(workflowId, reviewId, { helpful }, authHeaders())),
    onSuccess: (answer, { reviewId }) => {
      queryClient.setQueriesData<InfiniteData<ReviewPageResponse, number>>(
        { queryKey: listKey(workflowId) },
        (cached) =>
          cached && {
            ...cached,
            pages: cached.pages.map((page) => ({
              ...page,
              data: page.data.map((review) =>
                review.id === reviewId
                  ? { ...review, helpfulByMe: answer.helpful, helpfulCount: answer.helpfulCount }
                  : review,
              ),
            })),
          },
      );
    },
  });
}

export function useReportReview(workflowId: string, reviewId: string) {
  return useMutation({
    mutationFn: (body: ReportRequest) =>
      unwrap(reportWorkflowReview(workflowId, reviewId, body, authHeaders())),
  });
}

export function useMyWorkflowReport(workflowId: string, enabled: boolean) {
  return useQuery({
    queryKey: reportKey(workflowId),
    queryFn: () => unwrap(getMyWorkflowReport(workflowId, authHeaders())),
    enabled,
  });
}

export function useReportWorkflow(workflowId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: ReportWorkflowRequest) =>
      unwrap(reportWorkflow(workflowId, body, authHeaders())),
    onSuccess: (answer) => queryClient.setQueryData(reportKey(workflowId), answer),
  });
}
